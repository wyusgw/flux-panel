package loader

import (
	"errors"
	"fmt"
	"net"
	"reflect"
	"strings"
	"sync"

	"github.com/go-gost/core/logger"
	"github.com/go-gost/core/service"
	"github.com/wyusgw/flux-panel/fluxnode/x/config"
	"github.com/wyusgw/flux-panel/fluxnode/x/config/parsing"
	admission_parser "github.com/wyusgw/flux-panel/fluxnode/x/config/parsing/admission"
	auth_parser "github.com/wyusgw/flux-panel/fluxnode/x/config/parsing/auth"
	bypass_parser "github.com/wyusgw/flux-panel/fluxnode/x/config/parsing/bypass"
	chain_parser "github.com/wyusgw/flux-panel/fluxnode/x/config/parsing/chain"
	hop_parser "github.com/wyusgw/flux-panel/fluxnode/x/config/parsing/hop"
	hosts_parser "github.com/wyusgw/flux-panel/fluxnode/x/config/parsing/hosts"
	ingress_parser "github.com/wyusgw/flux-panel/fluxnode/x/config/parsing/ingress"
	limiter_parser "github.com/wyusgw/flux-panel/fluxnode/x/config/parsing/limiter"
	logger_parser "github.com/wyusgw/flux-panel/fluxnode/x/config/parsing/logger"
	observer_parser "github.com/wyusgw/flux-panel/fluxnode/x/config/parsing/observer"
	recorder_parser "github.com/wyusgw/flux-panel/fluxnode/x/config/parsing/recorder"
	resolver_parser "github.com/wyusgw/flux-panel/fluxnode/x/config/parsing/resolver"
	router_parser "github.com/wyusgw/flux-panel/fluxnode/x/config/parsing/router"
	sd_parser "github.com/wyusgw/flux-panel/fluxnode/x/config/parsing/sd"
	service_parser "github.com/wyusgw/flux-panel/fluxnode/x/config/parsing/service"
	"github.com/wyusgw/flux-panel/fluxnode/x/registry"
)

var defaultLoader loader

// Load prepares the registries for initial startup.
func Load(cfg *config.Config) error {
	if err := validateServices(cfg); err != nil {
		return err
	}
	return defaultLoader.Load(cfg)
}

type loader struct{ reloadMu sync.Mutex }

// Reload publishes the configuration only after the candidate services start.
// Listener initialization can fail only after releasing an existing port, so
// rebuild and start the previous configuration when that step fails.
func Reload(cfg *config.Config, start func(*config.Config) error) error {
	return reload(cfg, start, false)
}

// ReloadServices reloads the registry-backed services managed by the HTTP endpoint.
func ReloadServices(cfg *config.Config, start func(*config.Config) error) error {
	return reload(cfg, start, true)
}

func reload(cfg *config.Config, start func(*config.Config) error, servicesOnly bool) error {
	defaultLoader.reloadMu.Lock()
	defer defaultLoader.reloadMu.Unlock()
	if err := validateServices(cfg); err != nil {
		return err
	}
	previous := config.Global()
	if servicesOnly {
		var changed []string
		if !reflect.DeepEqual(cfg.API, previous.API) {
			changed = append(changed, "API")
		}
		if !reflect.DeepEqual(cfg.Metrics, previous.Metrics) {
			changed = append(changed, "metrics")
		}
		if !reflect.DeepEqual(cfg.Profiling, previous.Profiling) {
			changed = append(changed, "profiling")
		}
		if len(changed) > 0 {
			return fmt.Errorf("%s settings changed: send SIGHUP to reload process listeners", strings.Join(changed, ", "))
		}
	}
	activate := func(candidate *config.Config) error {
		if err := defaultLoader.Load(candidate); err != nil {
			return err
		}
		return start(candidate)
	}
	if err := activate(cfg); err != nil {
		if restoreErr := activate(previous); restoreErr != nil {
			return errors.Join(err, fmt.Errorf("restore previous configuration: %w", restoreErr))
		}
		return err
	}
	config.Set(cfg)
	return nil
}

func validateServices(cfg *config.Config) error {
	if cfg == nil {
		return errors.New("missing configuration")
	}
	names := make(map[string]bool, len(cfg.Services))
	for _, svc := range cfg.Services {
		if svc == nil || svc.Name == "" {
			return errors.New("missing service name")
		}
		if names[svc.Name] {
			return fmt.Errorf("duplicate service: %s", svc.Name)
		}
		names[svc.Name] = true
		if svc.Metadata["paused"] == true {
			continue
		}
		listenerType, handlerType := "tcp", "auto"
		if svc.Listener != nil && strings.TrimSpace(svc.Listener.Type) != "" {
			listenerType = svc.Listener.Type
		}
		if svc.Handler != nil && strings.TrimSpace(svc.Handler.Type) != "" {
			handlerType = svc.Handler.Type
		}
		if registry.ListenerRegistry().Get(listenerType) == nil {
			return fmt.Errorf("unknown listener: %s", listenerType)
		}
		if registry.HandlerRegistry().Get(handlerType) == nil {
			return fmt.Errorf("unknown handler: %s", handlerType)
		}
	}
	return nil
}

func (l *loader) Load(cfg *config.Config) error {
	logCfg := cfg.Log
	if logCfg == nil {
		logCfg = &config.LogConfig{}
	}
	logger.SetDefault(logger_parser.ParseLogger(&config.LoggerConfig{Log: logCfg}))

	tlsCfg, err := parsing.BuildDefaultTLSConfig(cfg.TLS)
	if err != nil {
		return err
	}
	parsing.SetDefaultTLSConfig(tlsCfg)

	if err := register(cfg); err != nil {
		return err
	}

	return nil
}

func register(cfg *config.Config) error {
	if cfg == nil {
		return nil
	}

	for name := range registry.LoggerRegistry().GetAll() {
		registry.LoggerRegistry().Unregister(name)
	}
	for _, loggerCfg := range cfg.Loggers {
		if err := registry.LoggerRegistry().Register(loggerCfg.Name, logger_parser.ParseLogger(loggerCfg)); err != nil {
			return err
		}
	}

	for name := range registry.AutherRegistry().GetAll() {
		registry.AutherRegistry().Unregister(name)
	}
	for _, autherCfg := range cfg.Authers {
		if err := registry.AutherRegistry().Register(autherCfg.Name, auth_parser.ParseAuther(autherCfg)); err != nil {
			return err
		}
	}

	for name := range registry.AdmissionRegistry().GetAll() {
		registry.AdmissionRegistry().Unregister(name)
	}
	for _, admissionCfg := range cfg.Admissions {
		if err := registry.AdmissionRegistry().Register(admissionCfg.Name, admission_parser.ParseAdmission(admissionCfg)); err != nil {
			return err
		}
	}

	for name := range registry.BypassRegistry().GetAll() {
		registry.BypassRegistry().Unregister(name)
	}
	for _, bypassCfg := range cfg.Bypasses {
		if err := registry.BypassRegistry().Register(bypassCfg.Name, bypass_parser.ParseBypass(bypassCfg)); err != nil {
			return err
		}
	}

	for name := range registry.ResolverRegistry().GetAll() {
		registry.ResolverRegistry().Unregister(name)
	}
	for _, resolverCfg := range cfg.Resolvers {
		r, err := resolver_parser.ParseResolver(resolverCfg)
		if err != nil {
			return err
		}
		if err := registry.ResolverRegistry().Register(resolverCfg.Name, r); err != nil {
			return err
		}
	}

	for name := range registry.HostsRegistry().GetAll() {
		registry.HostsRegistry().Unregister(name)
	}
	for _, hostsCfg := range cfg.Hosts {
		if err := registry.HostsRegistry().Register(hostsCfg.Name, hosts_parser.ParseHostMapper(hostsCfg)); err != nil {
			return err
		}
	}

	for name := range registry.IngressRegistry().GetAll() {
		registry.IngressRegistry().Unregister(name)
	}
	for _, ingressCfg := range cfg.Ingresses {
		if err := registry.IngressRegistry().Register(ingressCfg.Name, ingress_parser.ParseIngress(ingressCfg)); err != nil {
			return err
		}
	}

	for name := range registry.RouterRegistry().GetAll() {
		registry.RouterRegistry().Unregister(name)
	}
	for _, routerCfg := range cfg.Routers {
		if err := registry.RouterRegistry().Register(routerCfg.Name, router_parser.ParseRouter(routerCfg)); err != nil {
			return err
		}
	}

	for name := range registry.SDRegistry().GetAll() {
		registry.SDRegistry().Unregister(name)
	}
	for _, sdCfg := range cfg.SDs {
		if err := registry.SDRegistry().Register(sdCfg.Name, sd_parser.ParseSD(sdCfg)); err != nil {
			return err
		}
	}

	for name := range registry.ObserverRegistry().GetAll() {
		registry.ObserverRegistry().Unregister(name)
	}
	for _, observerCfg := range cfg.Observers {
		if err := registry.ObserverRegistry().Register(observerCfg.Name, observer_parser.ParseObserver(observerCfg)); err != nil {
			return err
		}
	}

	for name := range registry.RecorderRegistry().GetAll() {
		registry.RecorderRegistry().Unregister(name)
	}
	for _, recorderCfg := range cfg.Recorders {
		if err := registry.RecorderRegistry().Register(recorderCfg.Name, recorder_parser.ParseRecorder(recorderCfg)); err != nil {
			return err
		}
	}

	for name := range registry.TrafficLimiterRegistry().GetAll() {
		registry.TrafficLimiterRegistry().Unregister(name)
	}
	for _, limiterCfg := range cfg.Limiters {
		if err := registry.TrafficLimiterRegistry().Register(limiterCfg.Name, limiter_parser.ParseTrafficLimiter(limiterCfg)); err != nil {
			return err
		}
	}

	for name := range registry.ConnLimiterRegistry().GetAll() {
		registry.ConnLimiterRegistry().Unregister(name)
	}
	for _, limiterCfg := range cfg.CLimiters {
		if err := registry.ConnLimiterRegistry().Register(limiterCfg.Name, limiter_parser.ParseConnLimiter(limiterCfg)); err != nil {
			return err
		}
	}

	for name := range registry.RateLimiterRegistry().GetAll() {
		registry.RateLimiterRegistry().Unregister(name)
	}
	for _, limiterCfg := range cfg.RLimiters {
		if err := registry.RateLimiterRegistry().Register(limiterCfg.Name, limiter_parser.ParseRateLimiter(limiterCfg)); err != nil {
			return err
		}
	}

	for name := range registry.HopRegistry().GetAll() {
		registry.HopRegistry().Unregister(name)
	}
	for _, hopCfg := range cfg.Hops {
		hop, err := hop_parser.ParseHop(hopCfg, logger.Default())
		if err != nil {
			return err
		}
		if err := registry.HopRegistry().Register(hopCfg.Name, hop); err != nil {
			return err
		}
	}

	for name := range registry.ChainRegistry().GetAll() {
		registry.ChainRegistry().Unregister(name)
	}
	for _, chainCfg := range cfg.Chains {
		c, err := chain_parser.ParseChain(chainCfg, logger.Default())
		if err != nil {
			return err
		}
		if err := registry.ChainRegistry().Register(chainCfg.Name, c); err != nil {
			return err
		}
	}

	for name := range registry.ServiceRegistry().GetAll() {
		registry.ServiceRegistry().Unregister(name)
	}
	for _, svcCfg := range cfg.Services {
		var svc service.Service
		if svcCfg.Metadata["paused"] == true {
			// Keep the service addressable for resume, update and delete without binding a listener.
			svc = pausedService(svcCfg.Addr)
		} else {
			var err error
			svc, err = service_parser.ParseService(svcCfg)
			if err != nil {
				return err
			}
		}
		if svc != nil {
			if err := registry.ServiceRegistry().Register(svcCfg.Name, svc); err != nil {
				return err
			}
		}
	}

	return nil
}

type pausedService string

func (s pausedService) Serve() error    { return nil }
func (s pausedService) Close() error    { return nil }
func (s pausedService) Addr() net.Addr  { return s }
func (s pausedService) Network() string { return "paused" }
func (s pausedService) String() string  { return string(s) }
