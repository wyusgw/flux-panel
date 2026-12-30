package socket

import (
	"context"
	"io"
	"net"
	"net/http"
	"net/netip"
	"strings"
	"time"
)

type publicIPReport struct {
	Type string `json:"type"`
	IPv4 string `json:"ipv4"`
	IPv6 string `json:"ipv6"`
}

// Probe the node's own egress, independent of the panel's proxy and IP family.
func probePublicIP(ctx context.Context, family string) string {
	dialer := &net.Dialer{}
	transport := &http.Transport{
		DialContext: func(ctx context.Context, _, addr string) (net.Conn, error) {
			return dialer.DialContext(ctx, family, addr)
		},
		DisableKeepAlives: true,
	}
	client := &http.Client{Transport: transport, Timeout: 5 * time.Second,
		CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
	}
	endpoint := "https://api.ipify.org"
	if family == "tcp6" {
		endpoint = "https://api6.ipify.org"
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
	if err != nil {
		return ""
	}
	res, err := client.Do(req)
	if err != nil {
		return ""
	}
	defer res.Body.Close()
	if res.StatusCode != http.StatusOK {
		return ""
	}
	body, err := io.ReadAll(io.LimitReader(res.Body, 65))
	if err != nil || len(body) > 64 {
		return ""
	}
	return publicIPLiteral(string(body), family)
}

func publicIPLiteral(value, family string) string {
	ip, err := netip.ParseAddr(strings.TrimSpace(value))
	if err != nil || ip.Zone() != "" || ip.Is4In6() || ip.Is4() != (family == "tcp4") ||
		!ip.IsGlobalUnicast() || ip.IsPrivate() || netip.MustParsePrefix("100.64.0.0/10").Contains(ip) {
		return ""
	}
	return ip.String()
}

func reportPublicIPs(ctx context.Context, reports chan<- publicIPReport, probe func(context.Context, string) string) {
	ticker := time.NewTicker(30 * time.Minute)
	defer ticker.Stop()
	for {
		v4 := make(chan string, 1)
		go func() { v4 <- probe(ctx, "tcp4") }()
		ipv6 := probe(ctx, "tcp6")
		report := publicIPReport{Type: "public_ips", IPv4: <-v4, IPv6: ipv6}
		if report.IPv4 != "" || report.IPv6 != "" {
			select {
			case reports <- report:
			case <-ctx.Done():
				return
			}
		}
		select {
		case <-ticker.C:
		case <-ctx.Done():
			return
		}
	}
}
