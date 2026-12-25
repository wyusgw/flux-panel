package socket

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"time"

	"github.com/gorilla/websocket"
)

// Discover before each handshake so reconnecting nodes pick up changes from the panel.
func discoverPanelEndpoint(ctx context.Context, legacy *url.URL, dialer *websocket.Dialer) (*url.URL, error) {
	bootstrap := url.URL{Scheme: "http", Host: legacy.Host, Path: "/flow/config"}
	if legacy.Scheme == "wss" {
		bootstrap.Scheme = "https"
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, bootstrap.String(), nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("X-Node-Secret", legacy.Query().Get("secret"))
	transport := &http.Transport{Proxy: dialer.Proxy, DialContext: dialer.NetDialContext, TLSClientConfig: dialer.TLSClientConfig, DisableKeepAlives: true}
	client := http.Client{Transport: transport, Timeout: 10 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	res, err := client.Do(req)
	if err != nil {
		return nil, fmt.Errorf("读取面板连接配置失败: %w", err)
	}
	defer res.Body.Close()
	switch res.StatusCode {
	case http.StatusNotFound, http.StatusMethodNotAllowed:
		return legacy, nil
	case http.StatusOK:
	default:
		return nil, fmt.Errorf("读取面板连接配置失败: HTTP %d", res.StatusCode)
	}
	var config struct {
		WebSocketURL string `json:"websocketUrl"`
	}
	if err := json.NewDecoder(io.LimitReader(res.Body, 8192)).Decode(&config); err != nil {
		return nil, fmt.Errorf("解析面板连接配置失败: %w", err)
	}
	ref, err := url.Parse(config.WebSocketURL)
	if err != nil || config.WebSocketURL == "" || ref.User != nil || ref.RawQuery != "" || ref.ForceQuery || ref.Fragment != "" {
		return nil, fmt.Errorf("无效的面板 WebSocket 地址")
	}
	if !ref.IsAbs() && (ref.Host != "" || !strings.HasPrefix(ref.Path, "/")) {
		return nil, fmt.Errorf("面板 WebSocket 相对地址必须是绝对路径")
	}
	target := legacy.ResolveReference(ref)
	if target.Hostname() == "" || (target.Scheme != "ws" && target.Scheme != "wss") || (legacy.Scheme == "wss" && target.Scheme != "wss") || (bootstrap.Scheme == "http" && !strings.EqualFold(legacy.Host, target.Host)) {
		return nil, fmt.Errorf("不支持的面板 WebSocket 地址或不安全的连接配置")
	}
	target.RawQuery = legacy.RawQuery
	return target, nil
}
