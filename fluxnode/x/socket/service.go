package socket

import (
	"errors"
	"fmt"
	"maps"
	"sort"
	"strings"
	"sync"

	"github.com/go-gost/core/service"
	"github.com/wyusgw/flux-panel/fluxnode/x/config"
	parser "github.com/wyusgw/flux-panel/fluxnode/x/config/parsing/service"
	kill "github.com/wyusgw/flux-panel/fluxnode/x/internal/util/port"
	"github.com/wyusgw/flux-panel/fluxnode/x/registry"
)

func createServices(req createServicesRequest) error {

	if len(req.Data) == 0 {
		return errors.New("services list cannot be empty")
	}

	// 第一阶段：验证所有服务配置
	var parsedServices []struct {
		config  config.ServiceConfig
		service service.Service
	}

	reg := registry.ServiceRegistry()
	var registeredServices []string
	committed := false
	defer func() {
		if committed {
			return
		}
		for _, name := range registeredServices {
			reg.Unregister(name)
		}
		for _, parsed := range parsedServices[len(registeredServices):] {
			parsed.service.Close()
		}
	}()

	for _, serviceConfig := range req.Data {
		name := strings.TrimSpace(serviceConfig.Name)
		if name == "" {
			return errors.New("service name is required")
		}
		serviceConfig.Name = name

		if reg.IsRegistered(name) {
			return errors.New("service " + name + " already exists")
		}

		svc, err := parser.ParseService(&serviceConfig)
		if err != nil {
			return errors.New("create service " + name + " failed: " + err.Error())
		}

		parsedServices = append(parsedServices, struct {
			config  config.ServiceConfig
			service service.Service
		}{serviceConfig, svc})
	}

	// 第二阶段：注册所有服务
	for _, ps := range parsedServices {
		if err := reg.Register(ps.config.Name, ps.service); err != nil {
			return errors.New("service " + ps.config.Name + " already exists")
		}
		registeredServices = append(registeredServices, ps.config.Name)
	}

	// 持久化成功后再启动服务；写入失败时释放解析阶段已经绑定的端口。
	if err := config.OnUpdate(func(c *config.Config) error {
		next := *c
		next.Services = append([]*config.ServiceConfig(nil), c.Services...)
		for i := range parsedServices {
			next.Services = append(next.Services, &parsedServices[i].config)
		}
		if err := writeConfig(&next); err != nil {
			return err
		}
		c.Services = next.Services
		return nil
	}); err != nil {
		return fmt.Errorf("save services failed: %w", err)
	}
	committed = true
	for _, ps := range parsedServices {
		go ps.service.Serve()
	}

	return nil
}

var ErrUpdateServiceNotFound = errors.New("not found")
var ErrInvalidServiceUpdate = errors.New("invalid service update")

func updateServices(req updateServicesRequest) error {
	return updateConfiguredServices(req.Data, writeConfig, false)
}

// UpdateServices replaces existing services in the node management API's running configuration.
func UpdateServices(requested []config.ServiceConfig) error {
	return updateConfiguredServices(requested, nil, true)
}

func updateConfiguredServices(requested []config.ServiceConfig, save func(*config.Config) error, requireExisting bool) error {
	if len(requested) == 0 {
		return fmt.Errorf("%w: services list cannot be empty", ErrInvalidServiceUpdate)
	}

	serviceLifecycleMu.Lock()
	defer serviceLifecycleMu.Unlock()

	replacements := make(map[string]*config.ServiceConfig, len(requested))
	for i := range requested {
		name := strings.TrimSpace(requested[i].Name)
		if name == "" {
			return fmt.Errorf("%w: service name is required", ErrInvalidServiceUpdate)
		}
		if _, exists := replacements[name]; exists {
			return fmt.Errorf("%w: service %s appears more than once", ErrInvalidServiceUpdate, name)
		}
		requested[i].Name = name
		replacements[name] = &requested[i]
	}

	reg := registry.ServiceRegistry()
	previous := make(map[string]*config.ServiceConfig, len(requested))
	config.OnUpdate(func(c *config.Config) error {
		for _, entry := range c.Services {
			if _, updating := replacements[entry.Name]; updating {
				previous[entry.Name] = entry
			}
		}
		return nil
	})

	existing := make(map[string]service.Service, len(requested))
	for _, entry := range requested {
		if svc := reg.Get(entry.Name); svc != nil {
			if previous[entry.Name] == nil {
				return fmt.Errorf("running service %s has no configuration to restore", entry.Name)
			}
			existing[entry.Name] = svc
		} else if requireExisting {
			return fmt.Errorf("service %s %w", entry.Name, ErrUpdateServiceNotFound)
		}
	}
	prepared, err := prepareServiceRetirements(existing)
	if err != nil {
		return err
	}
	defer abortServiceRetirements(prepared)

	registered := make(map[string]service.Service, len(requested))
	stopped := make([]string, 0, len(requested))
	rollback := func(updateErr error) error {
		for name := range registered {
			reg.Unregister(name)
		}
		for _, name := range stopped {
			if previous[name].Metadata["paused"] == true {
				// 暂停状态的旧服务已释放端口，只恢复登记。
				if err := reg.Register(name, existing[name]); err != nil {
					updateErr = errors.Join(updateErr, fmt.Errorf("restore paused service %s failed: %w", name, err))
				}
				continue
			}
			svc, err := parser.ParseService(previous[name])
			if err == nil {
				err = reg.Register(name, svc)
				if err == nil {
					go svc.Serve()
				} else {
					svc.Close()
				}
			}
			if err != nil {
				updateErr = errors.Join(updateErr, fmt.Errorf("restore service %s failed: %w", name, err))
			}
		}
		return updateErr
	}

	for i := range requested {
		entry := &requested[i]
		name := entry.Name
		if existing[name] != nil {
			var closeErr error
			if finish := prepared[name]; finish != nil {
				delete(prepared, name)
				closeErr = finish(true)
			} else if err := existing[name].Close(); err != nil {
				return rollback(fmt.Errorf("close service %s failed: %w", name, err))
			}
			reg.Unregister(name)
			stopped = append(stopped, name)
			if closeErr != nil {
				return rollback(fmt.Errorf("close service %s failed: %w", name, closeErr))
			}
		}

		// The same request may replace a listener and install its missing TCP/UDP counterpart.
		svc, err := parser.ParseService(entry)
		if err != nil {
			return rollback(fmt.Errorf("create service %s failed: %w", name, err))
		}
		if err := reg.Register(name, svc); err != nil {
			svc.Close()
			return rollback(fmt.Errorf("register service %s failed: %w", name, err))
		}
		registered[name] = svc
	}
	err = config.OnUpdate(func(c *config.Config) error {
		next := *c
		next.Services = make([]*config.ServiceConfig, 0, len(c.Services)+len(requested))
		for _, entry := range c.Services {
			if replacement := replacements[entry.Name]; replacement != nil {
				next.Services = append(next.Services, replacement)
				delete(replacements, entry.Name)
			} else {
				next.Services = append(next.Services, entry)
			}
		}
		for i := range requested {
			if entry := replacements[requested[i].Name]; entry != nil {
				next.Services = append(next.Services, entry)
			}
		}
		if save != nil {
			if err := save(&next); err != nil {
				return err
			}
		}
		c.Services = next.Services
		return nil
	})
	if err != nil {
		return rollback(fmt.Errorf("save services failed: %w", err))
	}
	for _, entry := range requested {
		go registered[entry.Name].Serve()
	}
	return nil
}

var ErrDeleteServiceNotFound = errors.New("not found")

func deleteServices(req deleteServicesRequest) error {
	return deleteConfiguredServices(req.Services, writeConfig, false)
}

// DeleteServices removes registered services from the node management API's running configuration.
func DeleteServices(requested []string) error {
	return deleteConfiguredServices(requested, nil, true)
}

func deleteConfiguredServices(requested []string, save func(*config.Config) error, requireExisting bool) error {
	if len(requested) == 0 {
		return errors.New("services list cannot be empty")
	}

	serviceLifecycleMu.Lock()
	defer serviceLifecycleMu.Unlock()

	names := make(map[string]struct{}, len(requested))
	for _, serviceName := range requested {
		name := strings.TrimSpace(serviceName)
		if name == "" {
			return errors.New("service name is required")
		}
		names[name] = struct{}{}
	}

	reg := registry.ServiceRegistry()
	existing := make(map[string]service.Service, len(names))
	for name := range names {
		existing[name] = reg.Get(name)
		if requireExisting && existing[name] == nil {
			return fmt.Errorf("service %s %w", name, ErrDeleteServiceNotFound)
		}
	}
	prepared, err := prepareServiceRetirements(existing)
	if err != nil {
		return err
	}
	defer abortServiceRetirements(prepared)

	if requireExisting {
		for name, svc := range existing {
			if prepared[name] == nil {
				if err := svc.Close(); err != nil {
					return fmt.Errorf("stop service %s: %w", name, err)
				}
			}
		}
	}

	if err := config.OnUpdate(func(c *config.Config) error {
		next := *c
		next.Services = make([]*config.ServiceConfig, 0, len(c.Services))
		for _, s := range c.Services {
			if _, deleted := names[s.Name]; !deleted {
				next.Services = append(next.Services, s)
			}
		}
		if save != nil {
			if err := save(&next); err != nil {
				return err
			}
		}
		c.Services = next.Services
		return nil
	}); err != nil {
		return fmt.Errorf("保存服务删除失败: %w", err)
	}
	for name, finish := range prepared {
		delete(prepared, name)
		if err := finish(true); err != nil {
			fmt.Printf("服务已删除，关闭监听器时发生错误: %v\n", err)
		}
	}
	for name := range names {
		reg.Unregister(name)
	}
	return nil
}

func prepareServiceRetirements(services map[string]service.Service) (map[string]func(bool) error, error) {
	names := make([]string, 0, len(services))
	for name := range services {
		names = append(names, name)
	}
	sort.Strings(names)
	prepared := make(map[string]func(bool) error, len(names))
	for _, name := range names {
		svc, ok := services[name].(interface {
			PrepareRetire() (func(bool) error, error)
		})
		if !ok {
			continue
		}
		finish, err := svc.PrepareRetire()
		if err != nil {
			abortServiceRetirements(prepared)
			return nil, fmt.Errorf("停止服务 %s 失败: %w", name, err)
		}
		prepared[name] = finish
	}
	return prepared, nil
}

func abortServiceRetirements(prepared map[string]func(bool) error) {
	for _, finish := range prepared {
		_ = finish(false)
	}
}

var ErrPauseServiceNotFound = errors.New("not found")

var serviceLifecycleMu sync.Mutex

func pauseServices(req pauseServicesRequest) error {
	return pauseConfiguredServices(req.Services, writeConfig)
}

// PauseServices applies a pause to the node management API's running configuration.
func PauseServices(requested []string) error {
	return pauseConfiguredServices(requested, nil)
}

func pauseConfiguredServices(requested []string, save func(*config.Config) error) error {
	if len(requested) == 0 {
		return errors.New("services list cannot be empty")
	}
	serviceLifecycleMu.Lock()
	defer serviceLifecycleMu.Unlock()

	reg := registry.ServiceRegistry()
	serviceConfigs := make(map[string]*config.ServiceConfig)
	for _, entry := range config.Global().Services {
		serviceConfigs[entry.Name] = entry
	}
	names := make([]string, 0, len(requested))
	active := make(map[string]service.Service, len(requested))
	for _, serviceName := range requested {
		name := strings.TrimSpace(serviceName)
		if name == "" {
			return errors.New("service name is required")
		}
		svc := reg.Get(name)
		if svc == nil {
			return fmt.Errorf("service %s %w", name, ErrPauseServiceNotFound)
		}
		entry := serviceConfigs[name]
		if entry == nil {
			return fmt.Errorf("service %s configuration not found", name)
		}
		if active[name] == nil {
			active[name] = svc
			names = append(names, name)
		}
	}
	sort.Strings(names)

	prepared := make(map[string]func(bool) error, len(names))
	defer abortServiceRetirements(prepared)
	stopping := make([]*config.ServiceConfig, 0, len(names))
	for _, name := range names {
		entry, svc := serviceConfigs[name], active[name]
		if entry.Metadata["paused"] == true {
			if err := FlushPausedTraffic(svc); err != nil {
				return fmt.Errorf("service %s is paused, but its last traffic checkpoint failed: %w", name, err)
			}
			delete(active, name)
			continue
		}
		if preparer, ok := svc.(interface {
			PreparePause() (func(bool) error, error)
		}); ok {
			finish, err := preparer.PreparePause()
			if err != nil {
				return fmt.Errorf("prepare pause for service %s failed: %w", name, err)
			}
			prepared[name] = finish
		}
		stopping = append(stopping, entry)
	}
	if len(stopping) == 0 {
		return nil
	}

	// A service without a pause preparation hook must return its close error
	// before the paused configuration is written.
	var stopped []*config.ServiceConfig
	for _, entry := range stopping {
		if prepared[entry.Name] != nil {
			continue
		}
		if err := active[entry.Name].Close(); err != nil {
			return errors.Join(fmt.Errorf("pause service %s failed: %w", entry.Name, err), restorePauseListeners(stopped))
		}
		stopped = append(stopped, entry)
		if entry.Addr != "" {
			_ = kill.ForceClosePortConnections(entry.Addr)
		}
	}

	err := config.OnUpdate(func(c *config.Config) error {
		next := *c
		next.Services = append([]*config.ServiceConfig(nil), c.Services...)
		for i, entry := range next.Services {
			if active[entry.Name] == nil {
				continue
			}
			paused := *entry
			paused.Metadata = maps.Clone(entry.Metadata)
			if paused.Metadata == nil {
				paused.Metadata = make(map[string]any)
			}
			paused.Metadata["paused"] = true
			next.Services[i] = &paused
		}
		if save != nil {
			if err := save(&next); err != nil {
				return err
			}
		}
		c.Services = next.Services
		return nil
	})
	if err != nil {
		return errors.Join(fmt.Errorf("save paused services failed: %w", err), restorePauseListeners(stopped))
	}

	// The pause has committed. Keep the paused instances registered so a
	// retry can save any traffic recorded while their connections closed.
	var finishErr error
	for _, entry := range stopping {
		if finish := prepared[entry.Name]; finish != nil {
			delete(prepared, entry.Name)
			if err := finish(true); err != nil {
				finishErr = errors.Join(finishErr, fmt.Errorf("service %s is paused, but finalization failed: %w", entry.Name, err))
			}
		}
	}
	return finishErr
}

// FlushPausedTraffic leaves the instance registered until its remaining traffic is saved.
func FlushPausedTraffic(svc service.Service) error {
	if paused, ok := svc.(interface{ FlushPausedTraffic() error }); ok {
		return paused.FlushPausedTraffic()
	}
	return nil
}

func restorePauseListeners(stopped []*config.ServiceConfig) error {
	reg := registry.ServiceRegistry()
	var result error
	for _, entry := range stopped {
		svc, err := parser.ParseService(entry)
		if err == nil {
			reg.Unregister(entry.Name)
			err = reg.Register(entry.Name, svc)
			if err == nil {
				go svc.Serve()
			} else {
				svc.Close()
			}
		}
		if err != nil {
			result = errors.Join(result, fmt.Errorf("restore service %s failed: %w", entry.Name, err))
		}
	}
	return result
}

func resumeServices(req resumeServicesRequest) error {
	if len(req.Services) == 0 {
		return errors.New("services list cannot be empty")
	}

	// 第一阶段：验证所有服务是否存在，并筛选需要恢复的服务
	var servicesToResume []struct {
		name          string
		service       service.Service
		serviceConfig *config.ServiceConfig
	}
	var skippedServices []string

	cfg := config.Global()
	for _, serviceName := range req.Services {
		name := strings.TrimSpace(serviceName)
		if name == "" {
			return errors.New("service name is required")
		}

		// 检查服务是否存在
		svc := registry.ServiceRegistry().Get(name)
		if svc == nil {
			return errors.New(fmt.Sprintf("service %s not found", name))
		}

		// 查找配置中的服务
		var serviceConfig *config.ServiceConfig
		for _, s := range cfg.Services {
			if s.Name == name {
				serviceConfig = s
				break
			}
		}

		if serviceConfig == nil {
			return errors.New(fmt.Sprintf("service %s configuration not found", name))
		}

		// 检查是否处于暂停状态
		paused := false
		if serviceConfig.Metadata != nil {
			if pausedVal, exists := serviceConfig.Metadata["paused"]; exists && pausedVal == true {
				paused = true
			}
		}

		// 如果服务没有暂停(即正在运行)，跳过
		if !paused {
			skippedServices = append(skippedServices, name)
			continue
		}

		servicesToResume = append(servicesToResume, struct {
			name          string
			service       service.Service
			serviceConfig *config.ServiceConfig
		}{name, svc, serviceConfig})
	}

	// 第二阶段：事务性恢复所有服务
	var resumedServices []struct {
		name          string
		service       service.Service
		serviceConfig *config.ServiceConfig
	}

	// 逐个恢复服务，如果失败则回滚
	for _, str := range servicesToResume {
		if err := FlushPausedTraffic(str.service); err != nil {
			rollbackResumedServices(resumedServices)
			return fmt.Errorf("save paused service %s traffic before resuming: %w", str.name, err)
		}
		// 暂停的服务已经释放监听端口，解析失败时保留暂停登记。
		svc, err := parser.ParseService(str.serviceConfig)
		if err != nil {
			// 恢复失败，回滚已恢复的服务
			rollbackResumedServices(resumedServices)
			return errors.New(fmt.Sprintf("resume service %s failed: %s", str.name, err.Error()))
		}

		registry.ServiceRegistry().Unregister(str.name)
		if err := registry.ServiceRegistry().Register(str.name, svc); err != nil {
			svc.Close()
			// 恢复失败，回滚已恢复的服务
			rollbackResumedServices(resumedServices)
			return errors.New(fmt.Sprintf("service %s already exists", str.name))
		}

		go svc.Serve()

		// 记录已成功恢复的服务
		resumedServices = append(resumedServices, str)
	}

	// 第三阶段：更新配置，移除暂停状态
	err := config.OnUpdate(func(c *config.Config) error {
		for _, str := range servicesToResume {
			for i := range c.Services {
				if c.Services[i].Name == str.name {
					if c.Services[i].Metadata != nil {
						delete(c.Services[i].Metadata, "paused")
						// 如果 metadata 为空，设置为 nil
						if len(c.Services[i].Metadata) == 0 {
							c.Services[i].Metadata = nil
						}
					}
					break
				}
			}
		}
		return nil
	})

	if err != nil {
		// 配置更新失败，回滚所有已恢复的服务
		rollbackResumedServices(resumedServices)
		return errors.New(fmt.Sprintf("Failed to update config, rolling back resumed services: %v", err))
	}

	return nil
}

func rollbackResumedServices(resumedServices []struct {
	name          string
	service       service.Service
	serviceConfig *config.ServiceConfig
}) {
	for _, rss := range resumedServices {
		// 关闭已恢复的服务
		if svc := registry.ServiceRegistry().Get(rss.name); svc != nil {
			svc.Close()
		}

		// 重新标记为暂停状态
		config.OnUpdate(func(c *config.Config) error {
			for i := range c.Services {
				if c.Services[i].Name == rss.name {
					if c.Services[i].Metadata == nil {
						c.Services[i].Metadata = make(map[string]any)
					}
					c.Services[i].Metadata["paused"] = true
					break
				}
			}
			return nil
		})
	}
}

type resumeServicesRequest struct {
	Services []string `json:"services"`
}

type pauseServicesRequest struct {
	Services []string `json:"services"`
}

type deleteServicesRequest struct {
	Services []string `json:"services"`
}

type updateServicesRequest struct {
	Data []config.ServiceConfig `json:"data"`
}

type createServicesRequest struct {
	Data []config.ServiceConfig `json:"data"`
}
