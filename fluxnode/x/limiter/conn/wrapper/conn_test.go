package wrapper

import (
	"net"
	"sync"
	"testing"

	"github.com/wyusgw/flux-panel/fluxnode/x/limiter/conn"
)

func TestCloseReleasesConnectionCapacityOnce(t *testing.T) {
	limit := conn.NewLimiter(1)
	if !limit.Allow(1) {
		t.Fatal("initial connection should use the available slot")
	}
	peer, server := net.Pipe()
	defer peer.Close()
	wrapped := WrapConn(limit, server)

	var closers sync.WaitGroup
	for i := 0; i < 2; i++ {
		closers.Add(1)
		go func() {
			defer closers.Done()
			if err := wrapped.Close(); err != nil {
				t.Errorf("close failed: %v", err)
			}
		}()
	}
	closers.Wait()

	if !limit.Allow(1) {
		t.Fatal("closed connection did not release its slot")
	}
	if limit.Allow(1) {
		t.Fatal("closing the same connection twice released an extra slot")
	}
}
