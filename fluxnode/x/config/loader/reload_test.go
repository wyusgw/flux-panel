package loader

import (
	"errors"
	"strings"
	"testing"

	"github.com/wyusgw/flux-panel/fluxnode/x/config"
	"github.com/wyusgw/flux-panel/fluxnode/x/registry"
)

func TestRejectedReloadKeepsPreviousConfiguration(t *testing.T) {
	original := config.Global()
	defer config.Set(original)
	previous := &config.Config{Services: []*config.ServiceConfig{
		{Name: "previous", Metadata: map[string]any{"paused": true}},
	}}
	if err := Load(previous); err != nil {
		t.Fatal(err)
	}
	config.Set(previous)
	services := registry.ServiceRegistry()
	defer services.Unregister("previous")

	changed := *previous
	changed.Metrics = &config.MetricsConfig{Addr: ":1234"}
	if err := ReloadServices(&changed, func(*config.Config) error {
		t.Fatal("HTTP reload started a configuration with changed process listeners")
		return nil
	}); err == nil || !strings.Contains(err.Error(), "metrics settings changed") || config.Global().Metrics != nil || !services.IsRegistered("previous") {
		t.Fatal("HTTP reload did not preserve the active configuration")
	}

	invalid := &config.Config{Services: []*config.ServiceConfig{
		{Name: "new", Listener: &config.ListenerConfig{Type: "unknown-test-listener"}},
	}}
	if err := Reload(invalid, func(*config.Config) error {
		t.Fatal("started an invalid configuration")
		return nil
	}); err == nil || !services.IsRegistered("previous") {
		t.Fatal("invalid listener did not preserve the previous service")
	}

	candidate := &config.Config{Services: []*config.ServiceConfig{
		{Name: "candidate", Metadata: map[string]any{"paused": true}},
	}}
	startErr := errors.New("start failed")
	var restored bool
	err := Reload(candidate, func(cfg *config.Config) error {
		if cfg == candidate {
			return startErr
		}
		restored = services.IsRegistered("previous")
		return nil
	})
	if !errors.Is(err, startErr) || !restored || services.IsRegistered("candidate") || config.Global().Services[0].Name != "previous" {
		t.Fatal("failed activation did not restore the previous configuration")
	}
}
