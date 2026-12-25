package tls

import (
	mdata "github.com/go-gost/core/metadata"
	mdutil "github.com/wyusgw/flux-panel/fluxnode/x/metadata/util"
)

type metadata struct {
	mptcp bool
}

func (l *tlsListener) parseMetadata(md mdata.Metadata) (err error) {
	l.md.mptcp = mdutil.GetBool(md, "mptcp")

	return
}
