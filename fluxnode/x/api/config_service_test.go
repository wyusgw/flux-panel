package api

import (
	"errors"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/gin-gonic/gin"
	"github.com/wyusgw/flux-panel/fluxnode/x/config"
	"github.com/wyusgw/flux-panel/fluxnode/x/registry"
)

type pauseCheckpointFailure struct {
	closed bool
}

func (*pauseCheckpointFailure) Serve() error   { return nil }
func (*pauseCheckpointFailure) Addr() net.Addr { return nil }

func (*pauseCheckpointFailure) PreparePause() (func(bool) error, error) {
	return nil, errors.New("traffic checkpoint failed")
}

func (svc *pauseCheckpointFailure) Close() error {
	svc.closed = true
	return nil
}

func TestPauseEndpointsReportCheckpointFailure(t *testing.T) {
	previous := config.Global()
	t.Cleanup(func() { config.Set(previous) })
	for _, endpoint := range []string{"single", "batch"} {
		t.Run(endpoint, func(t *testing.T) {
			entry := &config.ServiceConfig{Name: "pause-test"}
			config.Set(&config.Config{Services: []*config.ServiceConfig{entry}})
			svc := &pauseCheckpointFailure{}
			services := registry.ServiceRegistry()
			if err := services.Register(entry.Name, svc); err != nil {
				t.Fatal(err)
			}
			t.Cleanup(func() { services.Unregister(entry.Name) })
			response := httptest.NewRecorder()
			ctx, _ := gin.CreateTestContext(response)
			ctx.Request = httptest.NewRequest(http.MethodPost, "/", strings.NewReader(`{"services":["pause-test"]}`))
			ctx.Request.Header.Set("Content-Type", "application/json")
			if endpoint == "single" {
				ctx.Params = gin.Params{{Key: "service", Value: entry.Name}}
				pauseService(ctx)
			} else {
				pauseServices(ctx)
			}
			if response.Code != http.StatusInternalServerError || !strings.Contains(response.Body.String(), "checkpoint failed") {
				t.Fatalf("expected checkpoint failure, got %d %s", response.Code, response.Body)
			}
			if svc.closed || config.Global().Services[0].Metadata["paused"] == true {
				t.Fatal("the failed pause changed the running service")
			}
		})
	}
}

type deleteCheckpointFailure struct{}

func (*deleteCheckpointFailure) Serve() error   { return nil }
func (*deleteCheckpointFailure) Addr() net.Addr { return nil }
func (*deleteCheckpointFailure) Close() error   { return errors.New("traffic checkpoint failed") }

func TestDeleteEndpointsKeepServiceWhenCheckpointFails(t *testing.T) {
	previous := config.Global()
	t.Cleanup(func() { config.Set(previous) })
	for _, endpoint := range []string{"single", "batch"} {
		t.Run(endpoint, func(t *testing.T) {
			entry := &config.ServiceConfig{Name: "delete-test"}
			config.Set(&config.Config{Services: []*config.ServiceConfig{entry}})
			svc := &deleteCheckpointFailure{}
			services := registry.ServiceRegistry()
			if err := services.Register(entry.Name, svc); err != nil {
				t.Fatal(err)
			}
			t.Cleanup(func() { services.Unregister(entry.Name) })
			response := httptest.NewRecorder()
			ctx, _ := gin.CreateTestContext(response)
			ctx.Request = httptest.NewRequest(http.MethodDelete, "/", strings.NewReader(`{"services":["delete-test"]}`))
			ctx.Request.Header.Set("Content-Type", "application/json")
			if endpoint == "single" {
				ctx.Params = gin.Params{{Key: "service", Value: entry.Name}}
				deleteService(ctx)
			} else {
				deleteServices(ctx)
			}
			if response.Code != http.StatusInternalServerError || !strings.Contains(response.Body.String(), "checkpoint failed") {
				t.Fatalf("expected checkpoint failure, got %d %s", response.Code, response.Body)
			}
			if services.Get(entry.Name) != svc || len(config.Global().Services) != 1 || config.Global().Services[0] != entry {
				t.Fatal("the failed delete removed the service or its configuration")
			}
		})
	}
}

func TestUpdateEndpointsKeepServiceWhenCheckpointFails(t *testing.T) {
	previous := config.Global()
	t.Cleanup(func() { config.Set(previous) })
	for _, endpoint := range []string{"single", "batch"} {
		t.Run(endpoint, func(t *testing.T) {
			entry := &config.ServiceConfig{Name: "update-test"}
			config.Set(&config.Config{Services: []*config.ServiceConfig{entry}})
			svc := &deleteCheckpointFailure{}
			services := registry.ServiceRegistry()
			if err := services.Register(entry.Name, svc); err != nil {
				t.Fatal(err)
			}
			t.Cleanup(func() { services.Unregister(entry.Name) })
			body := `{"name":"update-test","addr":":43210"}`
			if endpoint == "batch" {
				body = "[" + body + "]"
			}
			response := httptest.NewRecorder()
			ctx, _ := gin.CreateTestContext(response)
			ctx.Request = httptest.NewRequest(http.MethodPut, "/", strings.NewReader(body))
			ctx.Request.Header.Set("Content-Type", "application/json")
			if endpoint == "single" {
				ctx.Params = gin.Params{{Key: "service", Value: entry.Name}}
				updateService(ctx)
			} else {
				updateServices(ctx)
			}
			if response.Code != http.StatusInternalServerError || !strings.Contains(response.Body.String(), "checkpoint failed") {
				t.Fatalf("expected checkpoint failure, got %d %s", response.Code, response.Body)
			}
			if services.Get(entry.Name) != svc || len(config.Global().Services) != 1 || config.Global().Services[0] != entry {
				t.Fatal("the failed update removed the service or changed its configuration")
			}
		})
	}
}
