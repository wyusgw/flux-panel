package selector

import (
	"context"
	"testing"
	"time"

	"github.com/go-gost/core/chain"
	md "github.com/wyusgw/flux-panel/fluxnode/x/metadata"
)

func TestExitAddressRotation(t *testing.T) {
	var nodes []*chain.Node
	for _, priority := range []int{0, 0, 1, 1, 2} {
		nodes = append(nodes, chain.NewNode("", "", chain.MetadataNodeOption(md.NewMetadata(map[string]any{
			"backup": priority > 0, "exitPriority": priority,
		}))))
	}
	s := NewSelector(RoundRobinStrategy[*chain.Node](), FailFilter[*chain.Node](1, 30*time.Second), BackupFilter[*chain.Node]())
	pick := func() *chain.Node { return s.Select(context.Background(), nodes...) }
	if pick() != nodes[0] || pick() != nodes[1] {
		t.Fatal("primary rotation")
	}
	nodes[0].Marker().Mark()
	if pick() != nodes[1] {
		t.Fatal("healthy primary skipped")
	}
	nodes[1].Marker().Mark()
	first, second := pick(), pick()
	if !((first == nodes[2] && second == nodes[3]) || (first == nodes[3] && second == nodes[2])) {
		t.Fatal("backup rotation")
	}
	first.Marker().Mark()
	second.Marker().Mark()
	if pick() != nodes[4] {
		t.Fatal("second backup skipped")
	}
	nodes[0].Marker().Reset()
	if pick() != nodes[0] {
		t.Fatal("primary recovery")
	}
}
