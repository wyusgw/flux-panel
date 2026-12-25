package direct

import (
	"strings"

	mdata "github.com/go-gost/core/metadata"
	mdutil "github.com/wyusgw/flux-panel/fluxnode/x/metadata/util"
)

type metadata struct {
	action string
}

func (c *directConnector) parseMetadata(md mdata.Metadata) (err error) {
	c.md.action = strings.ToLower(mdutil.GetString(md, "action"))
	return
}
