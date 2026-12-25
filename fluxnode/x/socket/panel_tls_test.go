package socket

import (
	"context"
	"crypto/tls"
	"crypto/x509"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"

	"github.com/gorilla/websocket"
)

func TestPanelReporterWSS(t *testing.T) {
	gateway := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.TLS == nil || r.URL.Path != "/node/socket" || r.URL.Query().Get("secret") != "test-token" || r.URL.Query().Get("type") != "1" {
			http.Error(w, "invalid handshake", http.StatusBadRequest)
			return
		}
		upgrader := websocket.Upgrader{}
		conn, err := upgrader.Upgrade(w, r, nil)
		if err == nil {
			conn.Close()
		}
	}))
	defer gateway.Close()
	server := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodGet || r.URL.Path != "/flow/config" || r.Header.Get("X-Node-Secret") != "test-token" || r.URL.RawQuery != "" {
			http.Error(w, "invalid discovery request", http.StatusUnauthorized)
			return
		}
		json.NewEncoder(w).Encode(map[string]string{"websocketUrl": "wss" + strings.TrimPrefix(gateway.URL, "https") + "/node/socket"})
	}))
	defer server.Close()
	reporter := newPanelReporter(server.URL, "test-token", "test")
	defer reporter.Stop()
	if err := reporter.connect(); err == nil {
		t.Fatal("accepted an untrusted certificate")
	}
	roots := x509.NewCertPool()
	roots.AddCert(server.Certificate())
	roots.AddCert(gateway.Certificate())
	original := websocket.DefaultDialer
	dialer := *original
	dialer.TLSClientConfig = &tls.Config{RootCAs: roots}
	websocket.DefaultDialer = &dialer
	defer func() { websocket.DefaultDialer = original }()
	if err := reporter.connect(); err != nil {
		t.Fatal(err)
	}
}

func TestConnectionConfigCompatibility(t *testing.T) {
	for _, tc := range []struct {
		name   string
		status int
		target string
		want   string
	}{
		{"relative", 200, "/socket", "/socket"},
		{"old panel", 405, "", "/system-info"},
		{"unknown node", 401, "", ""},
		{"malformed config", 200, "", ""},
		{"foreign host on plain HTTP", 200, "ws://other.test/socket", ""},
		{"discovery redirect", 302, "", ""},
	} {
		t.Run(tc.name, func(t *testing.T) {
			srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				w.WriteHeader(tc.status)
				json.NewEncoder(w).Encode(map[string]string{"websocketUrl": tc.target})
			}))
			defer srv.Close()
			legacy, err := url.Parse("ws" + strings.TrimPrefix(srv.URL, "http") + "/system-info?secret=test")
			if err != nil {
				t.Fatal(err)
			}
			got, err := discoverPanelEndpoint(context.Background(), legacy, websocket.DefaultDialer)
			if tc.want == "" {
				if err == nil {
					t.Fatal("unexpected successful discovery")
				}
				return
			}
			if err != nil || got.Path != tc.want || got.RawQuery != legacy.RawQuery {
				t.Fatalf("unexpected endpoint %v, err %v", got, err)
			}
		})
	}
}
