package socket

import (
	"crypto/tls"
	"errors"
	"net"
	"testing"

	"github.com/go-gost/core/listener"
	"github.com/go-gost/core/metadata"
	"github.com/go-gost/x/config"
	"github.com/go-gost/x/config/parsing"
	parser "github.com/go-gost/x/config/parsing/service"
	_ "github.com/go-gost/x/handler/forward/local"
	"github.com/go-gost/x/logger"
	"github.com/go-gost/x/registry"
)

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

func TestUpdateServicesRestoresOriginalBatchWhenHandlerFails(t *testing.T) {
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

	old := func(name string) *config.ServiceConfig {
		return &config.ServiceConfig{
			Name: name, Addr: name, Logger: listenerType,
			Listener: &config.ListenerConfig{Type: listenerType},
			Handler:  &config.HandlerConfig{Type: "tcp"},
		}
	}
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
