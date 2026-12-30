package socket

import (
	"context"
	"testing"
	"time"
)

func TestPublicIPLiteral(t *testing.T) {
	for _, tc := range []struct{ raw, family, want string }{
		{"1.1.1.1\n", "tcp4", "1.1.1.1"}, {"2606:4700:4700::1111", "tcp6", "2606:4700:4700::1111"},
		{"8.8.8.8", "tcp6", ""}, {"::ffff:8.8.8.8", "tcp6", ""}, {"100.64.0.1", "tcp4", ""},
		{"fd00::1", "tcp6", ""}, {"10.0.0.1", "tcp4", ""}, {"error", "tcp4", ""},
	} {
		if got := publicIPLiteral(tc.raw, tc.family); got != tc.want {
			t.Errorf("%s: got %q", tc.raw, got)
		}
	}
}

func TestPublicIPReport(t *testing.T) {
	for _, pair := range [][2]string{{"1.1.1.1", "2606:4700:4700::1111"}, {"", "2606:4700:4700::1111"}, {"1.1.1.1", ""}, {"", ""}} {
		v4, v6 := pair[0], pair[1]
		ctx, cancel := context.WithCancel(context.Background())
		reports := make(chan publicIPReport)
		go reportPublicIPs(ctx, reports, func(_ context.Context, f string) string {
			if f == "tcp4" {
				return v4
			}
			return v6
		})
		select {
		case got := <-reports:
			if got != (publicIPReport{"public_ips", v4, v6}) {
				t.Errorf("unexpected report: %+v", got)
			}
		case <-time.After(time.Second):
			t.Error("no report")
		}
		cancel()
	}
}
