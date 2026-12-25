package socket

import (
	"crypto/tls"
	"encoding/json"
	"errors"
	"net"
	"os"
	"testing"

	"github.com/go-gost/core/listener"
	"github.com/go-gost/core/metadata"
	"github.com/wyusgw/flux-panel/fluxnode/x/config"
	"github.com/wyusgw/flux-panel/fluxnode/x/config/parsing"
	parser "github.com/wyusgw/flux-panel/fluxnode/x/config/parsing/service"
	_ "github.com/wyusgw/flux-panel/fluxnode/x/handler/forward/local"
	"github.com/wyusgw/flux-panel/fluxnode/x/logger"
	"github.com/wyusgw/flux-panel/fluxnode/x/registry"
	"github.com/wyusgw/flux-panel/fluxnode/x/service"
)

func TestNodeSettingsPersistWithUnchangedProxyWithoutOpeningAnotherConnection(t *testing.T) {
	useTemporaryConfigDirectory(t)
	t.Cleanup(func() { service.SetProtocolBlock(0, 0, 0, 0) })
	if err := os.WriteFile("config.json", []byte(`{"http":0,"settingsRevision":10}`), 0600); err != nil {
		t.Fatal(err)
	}

	// There is no panel connection to send a reply or to test an unchanged direct connection against.
	reporter := &WebSocketReporter{}
	data := map[string]interface{}{"http": 1, "proxy": "", "revision": int64(11)}
	if err := reporter.handleNodeSettings("SetNodeSettings", data); err != nil {
		t.Fatal(err)
	}

	contents, err := os.ReadFile("config.json")
	if err != nil {
		t.Fatal(err)
	}
	var saved struct {
		HTTP             int
		SettingsRevision int64
	}
	if err := json.Unmarshal(contents, &saved); err != nil {
		t.Fatal(err)
	}
	if saved.HTTP != 1 || saved.SettingsRevision != 11 {
		t.Fatalf("reconnect reads %+v, want HTTP=1 and revision=11", saved)
	}
}

type exclusiveTestListener struct {
	active map[string]bool
	addr   string
	closed chan struct{}
}

func (l *exclusiveTestListener) Init(metadata.Metadata) error {
	if l.active[l.addr] {
		return errors.New("address already in use")
	}
	l.active[l.addr] = true
	return nil
}

func (l *exclusiveTestListener) Addr() net.Addr { return &net.TCPAddr{} }

func (l *exclusiveTestListener) Accept() (net.Conn, error) {
	<-l.closed
	return nil, net.ErrClosed
}

func (l *exclusiveTestListener) Close() error {
	delete(l.active, l.addr)
	close(l.closed)
	return nil
}

func exclusiveServiceConfig(t *testing.T) (func(string) *config.ServiceConfig, map[string]bool) {
	t.Helper()
	const listenerType = "exclusive-test"
	oldTLS := parsing.DefaultTLSConfig()
	parsing.SetDefaultTLSConfig(&tls.Config{})
	t.Cleanup(func() { parsing.SetDefaultTLSConfig(oldTLS) })
	if err := registry.LoggerRegistry().Register(listenerType, logger.Nop()); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { registry.LoggerRegistry().Unregister(listenerType) })

	active := make(map[string]bool)
	err := registry.ListenerRegistry().Register(listenerType, func(opts ...listener.Option) listener.Listener {
		var options listener.Options
		for _, apply := range opts {
			apply(&options)
		}
		return &exclusiveTestListener{active: active, addr: options.Addr, closed: make(chan struct{})}
	})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { registry.ListenerRegistry().Unregister(listenerType) })
	previous := config.Global()
	t.Cleanup(func() { config.Set(previous) })

	return func(name string) *config.ServiceConfig {
		return &config.ServiceConfig{
			Name: name, Addr: name, Logger: listenerType,
			Listener: &config.ListenerConfig{Type: listenerType},
			Handler:  &config.HandlerConfig{Type: "tcp"},
		}
	}, active
}

func useTemporaryConfigDirectory(t *testing.T) {
	t.Helper()
	previous, err := os.Getwd()
	if err != nil {
		t.Fatal(err)
	}
	if err := os.Chdir(t.TempDir()); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() {
		if err := os.Chdir(previous); err != nil {
			t.Error(err)
		}
	})
}

func TestCreateServicesRollsBackWhenConfigWriteFails(t *testing.T) {
	useTemporaryConfigDirectory(t)
	serviceConfig, active := exclusiveServiceConfig(t)
	entry := serviceConfig("create_tcp")
	config.Set(&config.Config{})
	services := registry.ServiceRegistry()
	t.Cleanup(func() { services.Unregister(entry.Name) })
	if err := os.Mkdir("fluxnode.json", 0o700); err != nil {
		t.Fatal(err)
	}
	reporter := &WebSocketReporter{}
	request := []config.ServiceConfig{*entry}
	if err := reporter.handleAddService(request); err == nil {
		t.Fatal("expected config write failure")
	}
	if active[entry.Addr] || services.IsRegistered(entry.Name) || len(config.Global().Services) != 0 {
		t.Fatal("failed creation left a service active or configured")
	}
	if err := os.Remove("fluxnode.json"); err != nil {
		t.Fatal(err)
	}
	if err := reporter.handleAddService(request); err != nil {
		t.Fatal(err)
	}
	if !active[entry.Addr] || !services.IsRegistered(entry.Name) || len(config.Global().Services) != 1 {
		t.Fatal("retry did not register the new service")
	}
	if _, err := os.Stat("fluxnode.json"); err != nil {
		t.Fatal(err)
	}
}

func TestUpdateServicesRestoresOriginalBatchWhenHandlerFails(t *testing.T) {
	old, active := exclusiveServiceConfig(t)
	tcp, udp := old("test_tcp"), old("test_udp")
	config.Set(&config.Config{Services: []*config.ServiceConfig{tcp, udp}})
	services := registry.ServiceRegistry()
	for _, entry := range []*config.ServiceConfig{tcp, udp} {
		svc, err := parser.ParseService(entry)
		if err != nil {
			t.Fatal(err)
		}
		if err := services.Register(entry.Name, svc); err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { services.Unregister(entry.Name) })
	}
	first, second := old(tcp.Name), old(udp.Name)
	first.Addr = "new-address"
	second.Handler.Type = "unknown-test-handler"

	if err := updateServices(updateServicesRequest{Data: []config.ServiceConfig{*first, *second}}); err == nil {
		t.Fatal("expected the second service update to fail")
	}
	if !active[tcp.Addr] || !active[udp.Addr] || active[first.Addr] {
		t.Fatalf("expected both original listeners and no replacement, got %v", active)
	}
	current := config.Global()
	if current.Services[0] != tcp || current.Services[1] != udp {
		t.Fatal("failed update replaced the original service configurations")
	}
}

func TestUpdateServicesRestoresPausedBatchWithoutReopeningListeners(t *testing.T) {
	old, active := exclusiveServiceConfig(t)
	tcp, udp := old("paused_tcp"), old("paused_udp")
	tcp.Metadata = map[string]any{"paused": true}
	udp.Metadata = map[string]any{"paused": true}
	config.Set(&config.Config{Services: []*config.ServiceConfig{tcp, udp}})
	services := registry.ServiceRegistry()
	for _, entry := range []*config.ServiceConfig{tcp, udp} {
		if err := services.Register(entry.Name, &retirementTestService{closed: true}); err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { services.Unregister(entry.Name) })
	}
	first, second := old(tcp.Name), old(udp.Name)
	second.Handler.Type = "unknown-test-handler"
	if err := updateServices(updateServicesRequest{Data: []config.ServiceConfig{*first, *second}}); err == nil {
		t.Fatal("expected update failure")
	}
	if len(active) != 0 || !services.IsRegistered(tcp.Name) || !services.IsRegistered(udp.Name) {
		t.Fatal("rollback must keep both services registered with their listeners closed")
	}
	current := config.Global()
	if current.Services[0].Metadata["paused"] != true || current.Services[1].Metadata["paused"] != true {
		t.Fatal("rollback lost the paused state")
	}
}

type retirementTestService struct {
	prepared bool
	closed   bool
	err      error
}

func (*retirementTestService) Serve() error   { return nil }
func (*retirementTestService) Addr() net.Addr { return nil }
func (s *retirementTestService) Close() error {
	s.closed = true
	return nil
}

func (s *retirementTestService) PrepareRetire() (func(bool) error, error) {
	if s.err != nil {
		return nil, s.err
	}
	s.prepared = true
	return func(commit bool) error {
		s.prepared = false
		if commit {
			return s.Close()
		}
		return nil
	}, nil
}

func (s *retirementTestService) PreparePause() (func(bool) error, error) {
	return s.PrepareRetire()
}

func TestDeleteServicesRollsBackBatchWhenCheckpointFails(t *testing.T) {
	const first, second = "delete-first", "delete-second"
	listener := &retirementTestService{}
	failing := &retirementTestService{err: errors.New("checkpoint failed")}
	services := registry.ServiceRegistry()
	for name, svc := range map[string]*retirementTestService{first: listener, second: failing} {
		if err := services.Register(name, svc); err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { services.Unregister(name) })
	}
	if err := deleteServices(deleteServicesRequest{Services: []string{second, first}}); !errors.Is(err, failing.err) {
		t.Fatalf("expected checkpoint failure, got %v", err)
	}
	if listener.prepared || listener.closed || failing.closed {
		t.Fatal("failed batch deletion stopped a listener")
	}
	if services.Get(first) != listener || services.Get(second) != failing {
		t.Fatal("failed batch deletion removed a service")
	}
}

func TestPauseServicesKeepsTheBatchRunningUntilTrafficIsSaved(t *testing.T) {
	useTemporaryConfigDirectory(t)
	previous := config.Global()
	t.Cleanup(func() { config.Set(previous) })
	first := &config.ServiceConfig{Name: "pause-first"}
	second := &config.ServiceConfig{Name: "pause-second", Metadata: map[string]any{"keepAlive": true}}
	config.Set(&config.Config{Services: []*config.ServiceConfig{first, second}})
	checkpointErr := errors.New("checkpoint failed")
	listener := &retirementTestService{}
	failing := &retirementTestService{err: checkpointErr}
	services := registry.ServiceRegistry()
	for name, svc := range map[string]*retirementTestService{first.Name: listener, second.Name: failing} {
		if err := services.Register(name, svc); err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { services.Unregister(name) })
	}
	req := pauseServicesRequest{Services: []string{first.Name, second.Name}}
	if err := pauseServices(req); !errors.Is(err, checkpointErr) {
		t.Fatalf("expected checkpoint failure, got %v", err)
	}
	if listener.closed || listener.prepared || failing.closed || failing.prepared ||
		first.Metadata["paused"] == true || second.Metadata["paused"] == true {
		t.Fatal("failed checkpoint partially paused the batch")
	}
	if _, err := os.Stat("fluxnode.json"); !os.IsNotExist(err) {
		t.Fatalf("failed checkpoint changed the saved config: %v", err)
	}

	failing.err = nil
	if err := os.Mkdir("fluxnode.json", 0o700); err != nil {
		t.Fatal(err)
	}
	if err := pauseServices(req); err == nil {
		t.Fatal("expected configuration save failure")
	}
	if listener.closed || listener.prepared || failing.closed || failing.prepared {
		t.Fatal("failed configuration write stopped a service")
	}
	if err := os.Remove("fluxnode.json"); err != nil {
		t.Fatal(err)
	}
	if err := pauseServices(req); err != nil {
		t.Fatal(err)
	}
	if !listener.closed || !failing.closed || services.Get(first.Name) != listener || services.Get(second.Name) != failing {
		t.Fatal("retry must close both listeners and keep their registrations for resume")
	}
	persisted := &config.Config{}
	contents, err := os.ReadFile("fluxnode.json")
	if err != nil {
		t.Fatal(err)
	}
	if err := json.Unmarshal(contents, persisted); err != nil {
		t.Fatal(err)
	}
	if persisted.Services[0].Metadata["paused"] != true || persisted.Services[1].Metadata["paused"] != true ||
		persisted.Services[1].Metadata["keepAlive"] != true {
		t.Fatal("retry did not persist both paused states and preserve the other metadata")
	}
	if err := pauseServices(req); err != nil {
		t.Fatalf("repeating an acknowledged pause must succeed: %v", err)
	}
}

func TestUpdateServicesRollsBackBatchWhenCheckpointFails(t *testing.T) {
	old, active := exclusiveServiceConfig(t)
	first, second := old("update-first"), old("update-second")
	config.Set(&config.Config{Services: []*config.ServiceConfig{first, second}})
	listener := &retirementTestService{}
	failing := &retirementTestService{err: errors.New("checkpoint failed")}
	services := registry.ServiceRegistry()
	for name, svc := range map[string]*retirementTestService{first.Name: listener, second.Name: failing} {
		if err := services.Register(name, svc); err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { services.Unregister(name) })
	}
	firstEdit, secondEdit := *first, *second
	firstEdit.Addr, secondEdit.Addr = "new-first", "new-second"
	if err := updateServices(updateServicesRequest{Data: []config.ServiceConfig{firstEdit, secondEdit}}); !errors.Is(err, failing.err) {
		t.Fatalf("expected checkpoint failure, got %v", err)
	}
	if len(active) != 0 || listener.prepared || listener.closed || failing.closed ||
		services.Get(first.Name) != listener || services.Get(second.Name) != failing {
		t.Fatal("checkpoint failure changed the original batch")
	}
}
