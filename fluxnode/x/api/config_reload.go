package api

import (
	"net/http"

	"github.com/gin-gonic/gin"
	"github.com/wyusgw/flux-panel/fluxnode/x/config"
	"github.com/wyusgw/flux-panel/fluxnode/x/config/loader"
	"github.com/wyusgw/flux-panel/fluxnode/x/config/parsing/parser"
	"github.com/wyusgw/flux-panel/fluxnode/x/registry"
)

// swagger:parameters reloadConfigRequest
type reloadConfigRequest struct{}

// successful operation.
// swagger:response reloadConfigResponse
type reloadConfigResponse struct {
	Data Response
}

func reloadConfig(ctx *gin.Context) {
	// swagger:route POST /config/reload Reload reloadConfigRequest
	//
	// Hot reload config.
	//
	//     Security:
	//       basicAuth: []
	//
	//     Responses:
	//       200: reloadConfigResponse

	cfg, err := parser.Parse()
	if err != nil {
		writeError(ctx, NewError(http.StatusBadRequest, ErrCodeInvalid, err.Error()))
		return
	}

	if err := loader.ReloadServices(cfg, func(*config.Config) error {
		for _, svc := range registry.ServiceRegistry().GetAll() {
			go svc.Serve()
		}
		return nil
	}); err != nil {
		writeError(ctx, NewError(http.StatusBadRequest, ErrCodeInvalid, err.Error()))
		return
	}

	ctx.JSON(http.StatusOK, Response{
		Msg: "OK",
	})
}
