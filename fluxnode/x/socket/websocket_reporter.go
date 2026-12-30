package socket

import (
	"bytes"
	"compress/gzip"
	"context"
	"encoding/json"
	"fmt"
	"net"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"runtime"
	"strconv"
	"strings"
	"sync" // 新增：用于管理连接状态的互斥锁
	"time"

	"github.com/gorilla/websocket"
	"github.com/shirou/gopsutil/v3/cpu"
	"github.com/shirou/gopsutil/v3/disk"
	"github.com/shirou/gopsutil/v3/host"
	"github.com/shirou/gopsutil/v3/mem"
	psnet "github.com/shirou/gopsutil/v3/net"
	"github.com/wyusgw/flux-panel/fluxnode/x/config"
	xudp "github.com/wyusgw/flux-panel/fluxnode/x/internal/net/udp"
	"github.com/wyusgw/flux-panel/fluxnode/x/internal/util/crypto"
	"github.com/wyusgw/flux-panel/fluxnode/x/internal/util/panelproxy"
	"github.com/wyusgw/flux-panel/fluxnode/x/service"
)

// SystemInfo 系统信息结构体
type SystemInfo struct {
	*NetworkStats
	Uptime                 uint64  `json:"uptime"`                   // 开机时间	（秒）
	SampledAtMs            int64   `json:"sampled_at_ms"`            // 读取网卡计数的时间（Unix 毫秒）：面板按它算两次上报的间隔和速度
	CPUUsage               float64 `json:"cpu_usage"`                // CPU使用率（百分比）
	CPUModel               string  `json:"cpu_model"`                // CPU型号
	OSName                 string  `json:"os_name"`                  // 系统标识（发行版/平台，如 ubuntu、debian、windows、darwin）
	OSVersion              string  `json:"os_version"`               // 系统版本（如 22.04）
	KernelVersion          string  `json:"kernel_version"`           // 内核版本
	Arch                   string  `json:"arch"`                     // 系统架构（如 x86_64、aarch64）
	Virtualization         string  `json:"virtualization"`           // 虚拟化类型（如 kvm、docker，物理机为空）
	BootTime               uint64  `json:"boot_time"`                // 开机时间（Unix 秒）：面板据此区分服务器重启和统计范围变化
	MemoryUsage            float64 `json:"memory_usage"`             // 内存使用率（百分比）
	MemoryTotal            uint64  `json:"memory_total"`             // 内存总量（字节）
	MemoryUsed             uint64  `json:"memory_used"`              // 内存已用（字节）
	MemoryAvailable        uint64  `json:"memory_available"`         // 内存可用（字节）
	StorageUsage           float64 `json:"storage_usage"`            // 根文件系统使用率（百分比）
	StorageTotal           uint64  `json:"storage_total"`            // 存储总量（字节）
	StorageUsed            uint64  `json:"storage_used"`             // 存储已用（字节）
	StorageFree            uint64  `json:"storage_free"`             // 存储剩余（字节）
	InboundTCPConnections  int     `json:"inbound_tcp_connections"`  // 接收（入站）TCP 连接数：客户端连进本机监听端口的 TCP 连接
	OutboundTCPConnections int     `json:"outbound_tcp_connections"` // 发送（出站）TCP 连接数：本机主动向目标地址拨出的 TCP 连接
	InboundUDPConnections  int     `json:"inbound_udp_connections"`  // 接收（入站）活动 UDP 会话数：优先使用系统 conntrack 流表
	OutboundUDPConnections int     `json:"outbound_udp_connections"` // 发送（出站）活动 UDP 会话数：优先使用系统 conntrack 流表
}

// NetworkStats 网络统计信息
type NetworkStats struct {
	BytesReceived    uint64 `json:"bytes_received"`    // 接收字节数
	BytesTransmitted uint64 `json:"bytes_transmitted"` // 发送字节数
}

// CPUInfo CPU信息
type CPUInfo struct {
	Usage float64 `json:"usage"` // CPU使用率（百分比）
	Model string  `json:"model"` // CPU型号
}

// MemoryInfo 内存信息
type MemoryInfo struct {
	Usage     float64 `json:"usage"`     // 内存使用率（百分比）
	Total     uint64  `json:"total"`     // 内存总量（字节）
	Used      uint64  `json:"used"`      // 内存已用（字节）
	Available uint64  `json:"available"` // 内存可用（字节）
}

// StorageInfo 存储信息
type StorageInfo struct {
	Usage float64 `json:"usage"` // 根文件系统使用率（百分比）
	Total uint64  `json:"total"` // 存储总量（字节）
	Used  uint64  `json:"used"`  // 存储已用（字节）
	Free  uint64  `json:"free"`  // 存储剩余（字节）
}

// CommandMessage 命令消息结构体
type CommandMessage struct {
	Type      string      `json:"type"`
	Data      interface{} `json:"data"`
	RequestId string      `json:"requestId,omitempty"`
}

// CommandResponse 命令响应结构体
type CommandResponse struct {
	Type      string      `json:"type"`
	Success   bool        `json:"success"`
	Message   string      `json:"message"`
	Data      interface{} `json:"data,omitempty"`
	RequestId string      `json:"requestId,omitempty"`
}

// TcpPingRequest TCP ping请求结构体
type TcpPingRequest struct {
	IP        string `json:"ip"`
	Port      int    `json:"port"`
	Count     int    `json:"count"`
	Timeout   int    `json:"timeout"` // 超时时间(毫秒)
	RequestId string `json:"requestId,omitempty"`
}

// TcpPingResponse TCP ping响应结构体
type TcpPingResponse struct {
	IP           string        `json:"ip"`
	Port         int           `json:"port"`
	Success      bool          `json:"success"`
	AverageTime  float64       `json:"averageTime"` // 平均连接时间(ms)
	PacketLoss   float64       `json:"packetLoss"`  // 连接失败率(%)
	ErrorMessage string        `json:"errorMessage,omitempty"`
	RequestId    string        `json:"requestId,omitempty"`
	Attempts     []PingAttempt `json:"attempts,omitempty"` // 每一次连接尝试的明细，供面板逐行展示
}

// PingAttempt 单次 TCP 连接尝试的结果
type PingAttempt struct {
	Seq     int     `json:"seq"`             // 第几次尝试，从1开始
	Success bool    `json:"success"`         // 该次连接是否成功
	TimeMs  float64 `json:"timeMs"`          // 连接耗时(ms)，失败时为0
	Error   string  `json:"error,omitempty"` // 失败原因
}

// NetworkDiagnosisRequest Looking Glass 网络诊断请求结构体，Traceroute/MTR/DNS 查询/ICMP Ping 共用
type NetworkDiagnosisRequest struct {
	Host      string `json:"host"`
	MaxHops   int    `json:"maxHops"`
	RequestId string `json:"requestId,omitempty"`
}

// NetworkDiagnosisResponse Looking Glass 网络诊断响应结构体：直接返回系统命令的原始文本输出，
// 不做逐跳/逐行结构化解析（不同系统/版本的输出格式差异较大，解析成结构化数据容易漏跳或出错，
// 面板端用等宽字体原样显示即可，这也是多数公开 Looking Glass 工具的做法）
type NetworkDiagnosisResponse struct {
	Host         string `json:"host"`
	Success      bool   `json:"success"`
	Output       string `json:"output,omitempty"`
	ErrorMessage string `json:"errorMessage,omitempty"`
	RequestId    string `json:"requestId,omitempty"`
}

type WebSocketReporter struct {
	url              string
	discoverEndpoint bool
	conn             *websocket.Conn
	reconnectTime    time.Duration
	pingInterval     time.Duration
	configInterval   time.Duration
	ctx              context.Context
	cancel           context.CancelFunc
	connected        bool
	connecting       bool              // 新增：正在连接状态
	connMutex        sync.Mutex        // 新增：连接状态锁
	aesCrypto        *crypto.AESCrypto // 新增：AES加密器
}

// NewWebSocketReporter 创建一个新的WebSocket报告器
func NewWebSocketReporter(serverURL string, secret string) *WebSocketReporter {
	ctx, cancel := context.WithCancel(context.Background())

	// 创建 AES 加密器
	aesCrypto, err := crypto.NewAESCrypto(secret)
	if err != nil {
		fmt.Printf("创建 AES 加密器失败: %v\n", err)
		aesCrypto = nil
	} else {
		fmt.Printf("AES 加密器创建成功\n")
	}

	return &WebSocketReporter{
		url:            serverURL,
		reconnectTime:  5 * time.Second,  // 重连间隔
		pingInterval:   time.Second,      // 系统信息上报间隔
		configInterval: 10 * time.Minute, // 配置上报间隔
		ctx:            ctx,
		cancel:         cancel,
		connected:      false,
		connecting:     false,
		aesCrypto:      aesCrypto,
	}
}

// Start 启动WebSocket报告器
func (w *WebSocketReporter) Start() {
	go w.run()
}

// Stop 停止WebSocket报告器
func (w *WebSocketReporter) Stop() {
	w.cancel()
	if w.conn != nil {
		w.conn.Close()
	}

}

// run 主运行循环
func (w *WebSocketReporter) run() {
	for {
		select {
		case <-w.ctx.Done():
			return
		default:
			// 检查连接状态，避免重复连接
			w.connMutex.Lock()
			needConnect := !w.connected && !w.connecting
			w.connMutex.Unlock()

			if needConnect {
				if err := w.connect(); err != nil {
					fmt.Printf("WebSocket连接失败: %v，%v后重试\n", err, w.reconnectTime)
					select {
					case <-time.After(w.reconnectTime):
						continue
					case <-w.ctx.Done():
						return
					}
				}
			}

			// 连接成功，开始发送消息
			if w.connected {
				w.handleConnection()
			} else {
				// 如果连接失败，等待重试
				select {
				case <-time.After(w.reconnectTime):
					continue
				case <-w.ctx.Done():
					return
				}
			}
		}
	}
}

// connect 建立WebSocket连接
func (w *WebSocketReporter) connect() error {
	w.connMutex.Lock()
	defer w.connMutex.Unlock()

	// 如果已经在连接中或已连接，直接返回
	if w.connecting || w.connected {
		return nil
	}

	// 设置连接中状态
	w.connecting = true
	defer func() {
		w.connecting = false
	}()

	// 重新读取 config.json 获取最新的协议配置
	type LocalConfig struct {
		Addr             string `json:"addr"`
		Secret           string `json:"secret"`
		Http             int    `json:"http"`
		Tls              int    `json:"tls"`
		Socks            int    `json:"socks"`
		Ss               int    `json:"ss"`
		Proxy            string `json:"proxy"`
		SettingsRevision int64  `json:"settingsRevision"`
	}

	var cfg LocalConfig
	if b, err := os.ReadFile("config.json"); err == nil {
		json.Unmarshal(b, &cfg)
	}

	// 使用最新的配置重新构建 URL
	u, err := url.Parse(w.url)
	if err != nil {
		return err
	}
	query := u.Query()
	query.Set("http", strconv.Itoa(cfg.Http))
	query.Set("tls", strconv.Itoa(cfg.Tls))
	query.Set("socks", strconv.Itoa(cfg.Socks))
	query.Set("ss", strconv.Itoa(cfg.Ss))
	u.RawQuery = query.Encode()

	// 复制一份，避免修改全局 DefaultDialer
	dialer := *websocket.DefaultDialer
	dialer.HandshakeTimeout = 10 * time.Second
	// 配置了 proxy 时，通过 SOCKS5 代理连接面板
	dialContext, err := panelproxy.DialContext(cfg.Proxy)
	if err != nil {
		return err
	}
	if dialContext != nil {
		dialer.Proxy = nil
		dialer.NetDialContext = dialContext
	}

	if w.discoverEndpoint {
		u, err = discoverPanelEndpoint(w.ctx, u, &dialer)
		if err != nil {
			return err
		}
	}

	headers := make(http.Header)
	if w.aesCrypto != nil {
		snapshot, err := json.Marshal(map[string]interface{}{
			"proxy": cfg.Proxy, "http": cfg.Http, "tls": cfg.Tls, "socks": cfg.Socks, "ss": cfg.Ss,
			"revision": cfg.SettingsRevision,
		})
		if err != nil {
			return err
		}
		encrypted, err := w.aesCrypto.Encrypt(snapshot)
		if err != nil {
			return fmt.Errorf("无法加密节点配置确认: %w", err)
		}
		headers.Set("X-Node-Settings", encrypted)
	}
	conn, _, err := dialer.Dial(u.String(), headers)
	if err != nil {
		return fmt.Errorf("连接WebSocket失败: %v", err)
	}

	// 如果在连接过程中已经有连接了，关闭新连接
	if w.conn != nil && w.connected {
		conn.Close()
		return nil
	}

	w.conn = conn
	w.connected = true

	// 设置关闭处理器来检测连接状态
	w.conn.SetCloseHandler(func(code int, text string) error {
		w.connMutex.Lock()
		w.connected = false
		w.connMutex.Unlock()
		return nil
	})

	fmt.Printf("WebSocket连接建立成功 (http=%d, tls=%d, socks=%d, ss=%d)\n", cfg.Http, cfg.Tls, cfg.Socks, cfg.Ss)
	return nil
}

// handleConnection 处理WebSocket连接
func (w *WebSocketReporter) handleConnection() {
	defer func() {
		w.connMutex.Lock()
		if w.conn != nil {
			w.conn.Close()
			w.conn = nil
		}
		w.connected = false
		w.connMutex.Unlock()
		fmt.Printf("WebSocket连接已关闭\n")
	}()

	// 启动消息接收goroutine
	go w.receiveMessages()

	// 连接建立后立即推送一次系统信息，不等第一个 ticker 周期，
	// 避免节点刚上线时面板那边连接数/CPU/内存等信息要等最多一个周期才有数据
	initialSysInfo := w.collectSystemInfo()
	if err := w.sendReport(initialSysInfo); err != nil {
		fmt.Printf("发送系统信息失败: %v，准备重连\n", err)
		return
	}

	probeCtx, cancel := context.WithCancel(w.ctx)
	defer cancel()
	reports := make(chan publicIPReport)
	go reportPublicIPs(probeCtx, reports, probePublicIP)

	// 主发送循环
	ticker := time.NewTicker(w.pingInterval)
	defer ticker.Stop()

	for {
		select {
		case <-w.ctx.Done():
			return
		case report := <-reports:
			if err := w.sendReport(report); err != nil {
				return
			}
		case <-ticker.C:
			// 检查连接状态
			w.connMutex.Lock()
			isConnected := w.connected
			w.connMutex.Unlock()

			if !isConnected {
				return
			}

			// 获取系统信息并发送
			sysInfo := w.collectSystemInfo()
			if err := w.sendReport(sysInfo); err != nil {
				fmt.Printf("发送系统信息失败: %v，准备重连\n", err)
				return
			}
		}
	}
}

// collectSystemInfo 收集系统信息
func (w *WebSocketReporter) collectSystemInfo() SystemInfo {
	// 网速按两次网卡采样之间的毫秒间隔计算。
	networkStats := getNetworkStats()
	sampledAt := time.Now().UnixMilli()
	cpuInfo := getCPUInfo()
	memoryInfo := getMemoryInfo()
	storageInfo := getStorageInfo()
	osInfo := getOSInfo()
	inboundTCP, outboundTCP, inboundUDP, outboundUDP := getConnectionDirectionStats()

	return SystemInfo{
		NetworkStats:           networkStats,
		Uptime:                 getUptime(),
		SampledAtMs:            sampledAt,
		CPUUsage:               cpuInfo.Usage,
		CPUModel:               cpuInfo.Model,
		OSName:                 osInfo.Name,
		OSVersion:              osInfo.Version,
		KernelVersion:          osInfo.Kernel,
		Arch:                   osInfo.Arch,
		Virtualization:         osInfo.Virtualization,
		BootTime:               getBootTime(),
		MemoryUsage:            memoryInfo.Usage,
		MemoryTotal:            memoryInfo.Total,
		MemoryUsed:             memoryInfo.Used,
		MemoryAvailable:        memoryInfo.Available,
		StorageUsage:           storageInfo.Usage,
		StorageTotal:           storageInfo.Total,
		StorageUsed:            storageInfo.Used,
		StorageFree:            storageInfo.Free,
		InboundTCPConnections:  inboundTCP,
		OutboundTCPConnections: outboundTCP,
		InboundUDPConnections:  inboundUDP,
		OutboundUDPConnections: outboundUDP,
	}
}

// getConnectionDirectionStats 按协议+方向统计当前连接数，供节点状态页"点击上/下行"展示：
// 接收（入站）＝客户端连接到本机监听端口的连接（TCP 本地端口命中某个 LISTEN 端口）；
// 发送（出站）＝本机主动向目标地址拨出的连接（TCP 本地端口是临时端口，不在监听端口集合里）。
// 优先从系统 conntrack 表统计具有空闲超时的入站/出站 UDP 流；系统未提供 conntrack 时，
// 回退为应用维护的入站会话数和系统中设置了远端地址的 UDP 套接字数。
func getConnectionDirectionStats() (inboundTCP int, outboundTCP int, inboundUDP int, outboundUDP int) {
	if tcpConns, err := psnet.Connections("tcp"); err == nil {
		listenPorts := make(map[uint32]struct{})
		for _, c := range tcpConns {
			if c.Status == "LISTEN" {
				listenPorts[c.Laddr.Port] = struct{}{}
			}
		}
		for _, c := range tcpConns {
			if c.Status != "ESTABLISHED" {
				continue
			}
			if _, isListenPort := listenPorts[c.Laddr.Port]; isListenPort {
				inboundTCP++
			} else {
				outboundTCP++
			}
		}
	}

	if in, out, ok := xudp.ConntrackSessions(); ok {
		inboundUDP, outboundUDP = in, out
		return
	}
	inboundUDP = xudp.ActiveSessions()
	if udpConns, err := psnet.Connections("udp"); err == nil {
		for _, c := range udpConns {
			if c.Raddr.Port != 0 {
				outboundUDP++
			}
		}
	}
	return
}

func (w *WebSocketReporter) sendReport(report any) error {
	w.connMutex.Lock()
	defer w.connMutex.Unlock()

	if w.conn == nil || !w.connected {
		return fmt.Errorf("连接未建立")
	}

	// 转换为JSON
	jsonData, err := json.Marshal(report)
	if err != nil {
		return fmt.Errorf("序列化系统信息失败: %v", err)
	}

	var messageData []byte

	// 如果有加密器，则加密数据
	if w.aesCrypto != nil {
		encryptedData, err := w.aesCrypto.Encrypt(jsonData)
		if err != nil {
			fmt.Printf("加密失败，发送原始数据: %v\n", err)
			messageData = jsonData
		} else {
			// 创建加密消息包装器
			encryptedMessage := map[string]interface{}{
				"encrypted": true,
				"data":      encryptedData,
				"timestamp": time.Now().Unix(),
			}
			messageData, err = json.Marshal(encryptedMessage)
			if err != nil {
				fmt.Printf("序列化加密消息失败，发送原始数据: %v\n", err)
				messageData = jsonData
			}
		}
	} else {
		messageData = jsonData
	}

	// 设置写入超时
	w.conn.SetWriteDeadline(time.Now().Add(5 * time.Second))

	if err := w.conn.WriteMessage(websocket.TextMessage, messageData); err != nil {
		w.connected = false // 标记连接已断开
		return fmt.Errorf("写入消息失败: %v", err)
	}

	return nil
}

// receiveMessages 接收服务端发送的消息
func (w *WebSocketReporter) receiveMessages() {
	for {
		select {
		case <-w.ctx.Done():
			return
		default:
			w.connMutex.Lock()
			conn := w.conn
			connected := w.connected
			w.connMutex.Unlock()

			if conn == nil || !connected {
				return
			}

			// 设置读取超时
			conn.SetReadDeadline(time.Now().Add(30 * time.Second))

			messageType, message, err := conn.ReadMessage()
			if err != nil {
				if websocket.IsUnexpectedCloseError(err, websocket.CloseGoingAway, websocket.CloseAbnormalClosure) {
					fmt.Printf("WebSocket读取消息错误: %v\n", err)
				}
				w.connMutex.Lock()
				w.connected = false
				w.connMutex.Unlock()
				return
			}

			// 处理接收到的消息
			w.handleReceivedMessage(messageType, message)
		}
	}
}

// handleReceivedMessage 处理接收到的消息
func (w *WebSocketReporter) handleReceivedMessage(messageType int, message []byte) {
	switch messageType {
	case websocket.TextMessage:
		// 先检查是否是加密消息
		var encryptedWrapper struct {
			Encrypted bool   `json:"encrypted"`
			Data      string `json:"data"`
			Timestamp int64  `json:"timestamp"`
		}

		// 尝试解析为加密消息格式
		if err := json.Unmarshal(message, &encryptedWrapper); err == nil && encryptedWrapper.Encrypted {
			if w.aesCrypto != nil {
				// 解密数据
				decryptedData, err := w.aesCrypto.Decrypt(encryptedWrapper.Data)
				if err != nil {
					fmt.Printf("解密失败: %v\n", err)
					w.sendErrorResponse("DecryptError", fmt.Sprintf("解密失败: %v", err))
					return
				}
				message = decryptedData
			} else {
				fmt.Printf("收到加密消息但没有加密器\n")
				w.sendErrorResponse("NoDecryptor", "没有可用的解密器")
				return
			}
		}
		// 先尝试解析是否是压缩消息
		var compressedMsg struct {
			Type       string          `json:"type"`
			Compressed bool            `json:"compressed"`
			Data       json.RawMessage `json:"data"`
			RequestId  string          `json:"requestId,omitempty"`
		}

		if err := json.Unmarshal(message, &compressedMsg); err == nil && compressedMsg.Compressed {
			// 处理压缩消息
			fmt.Printf("收到压缩消息，正在解压...\n")

			// 解压数据
			gzipReader, err := gzip.NewReader(bytes.NewReader(compressedMsg.Data))
			if err != nil {
				fmt.Printf("创建解压读取器失败: %v\n", err)
				w.sendErrorResponse("DecompressError", fmt.Sprintf("解压失败: %v", err))
				return
			}
			defer gzipReader.Close()

			var decompressedData bytes.Buffer
			if _, err := decompressedData.ReadFrom(gzipReader); err != nil {
				fmt.Printf("解压数据失败: %v\n", err)
				w.sendErrorResponse("DecompressError", fmt.Sprintf("解压失败: %v", err))
				return
			}

			// 使用解压后的数据继续处理
			message = decompressedData.Bytes()

			// 构建解压后的命令消息
			var cmdMsg CommandMessage
			cmdMsg.Type = compressedMsg.Type
			cmdMsg.RequestId = compressedMsg.RequestId
			if err := json.Unmarshal(message, &cmdMsg.Data); err != nil {
				fmt.Printf("解析解压后的命令数据失败: %v\n", err)
				w.sendErrorResponse("ParseError", fmt.Sprintf("解析命令失败: %v", err))
				return
			}

			if cmdMsg.Type != "call" {
				w.routeCommand(cmdMsg)
			}
		} else {
			// 处理普通消息
			var cmdMsg CommandMessage
			if err := json.Unmarshal(message, &cmdMsg); err != nil {
				fmt.Printf("解析命令消息失败: %v\n", err)
				w.sendErrorResponse("ParseError", fmt.Sprintf("解析命令失败: %v", err))
				return
			}
			if cmdMsg.Type != "call" {
				w.routeCommand(cmdMsg)
			}
		}

	default:
		fmt.Printf("收到未知类型消息: %d\n", messageType)
	}
}

var diagnosticSlots = make(chan struct{}, 4)

// Diagnostics can wait on network I/O without blocking the stream of management commands.
func (w *WebSocketReporter) routeCommand(cmd CommandMessage) {
	switch cmd.Type {
	case "TcpPing", "Traceroute", "Mtr", "DnsQuery", "IcmpPing":
		w.connMutex.Lock()
		conn := w.conn
		w.connMutex.Unlock()
		select {
		case diagnosticSlots <- struct{}{}:
			go func() {
				defer func() { <-diagnosticSlots }()
				w.runCommand(cmd, conn)
			}()
		default:
			w.sendCommandResponse(CommandResponse{Type: cmd.Type + "Response", RequestId: cmd.RequestId,
				Message: "节点正在处理其他诊断，请稍后重试"}, conn)
		}
	default:
		w.runCommand(cmd, nil)
	}
}

func (w *WebSocketReporter) runCommand(cmd CommandMessage, replyConn *websocket.Conn) {
	jsonBytes, errs := json.Marshal(cmd)
	if errs != nil {
		fmt.Println("Error marshaling JSON:", errs)
		return
	}

	if cmd.Type == "SetProxy" || cmd.Type == "SetNodeSettings" {
		fmt.Println("收到命令: ", cmd.Type)
	} else {
		fmt.Println("收到命令: ", string(jsonBytes))
	}
	var err error
	var response CommandResponse
	persistConfig := true

	// 传递 requestId
	response.RequestId = cmd.RequestId

	switch cmd.Type {
	// Service 相关命令
	case "AddService":
		persistConfig = false
		err = w.handleAddService(cmd.Data)
		response.Type = "AddServiceResponse"
	case "UpdateService":
		persistConfig = false
		err = w.handleUpdateService(cmd.Data)
		response.Type = "UpdateServiceResponse"
	case "DeleteService":
		persistConfig = false
		err = w.handleDeleteService(cmd.Data)
		response.Type = "DeleteServiceResponse"
	case "PauseService":
		persistConfig = false
		err = w.handlePauseService(cmd.Data)
		response.Type = "PauseServiceResponse"
	case "ResumeService":
		err = w.handleResumeService(cmd.Data)
		response.Type = "ResumeServiceResponse"

	// Chain 相关命令
	case "AddChains":
		err = w.handleAddChain(cmd.Data)
		response.Type = "AddChainsResponse"
	case "UpdateChains":
		err = w.handleUpdateChain(cmd.Data)
		response.Type = "UpdateChainsResponse"
	case "DeleteChains":
		err = w.handleDeleteChain(cmd.Data)
		response.Type = "DeleteChainsResponse"

	// Limiter 相关命令
	case "AddLimiters":
		err = w.handleAddLimiter(cmd.Data)
		response.Type = "AddLimitersResponse"
	case "UpdateLimiters":
		err = w.handleUpdateLimiter(cmd.Data)
		response.Type = "UpdateLimitersResponse"
	case "DeleteLimiters":
		err = w.handleDeleteLimiter(cmd.Data)
		response.Type = "DeleteLimitersResponse"

	// 连接数/IP 限制器相关命令
	case "AddCLimiters":
		err = w.handleAddCLimiter(cmd.Data)
		response.Type = "AddCLimitersResponse"
	case "UpdateCLimiters":
		err = w.handleUpdateCLimiter(cmd.Data)
		response.Type = "UpdateCLimitersResponse"
	case "DeleteCLimiters":
		err = w.handleDeleteCLimiter(cmd.Data)
		response.Type = "DeleteCLimitersResponse"

	// TCP Ping 诊断命令
	case "TcpPing":
		persistConfig = false
		var tcpPingResult TcpPingResponse
		tcpPingResult, err = w.handleTcpPing(cmd.Data)
		response.Type = "TcpPingResponse"
		response.Data = tcpPingResult

	// Looking Glass 网络诊断命令
	case "Traceroute":
		persistConfig = false
		var traceResult NetworkDiagnosisResponse
		traceResult, err = w.handleTraceroute(cmd.Data)
		response.Type = "TracerouteResponse"
		response.Data = traceResult
	case "Mtr":
		persistConfig = false
		var mtrResult NetworkDiagnosisResponse
		mtrResult, err = w.handleMtr(cmd.Data)
		response.Type = "MtrResponse"
		response.Data = mtrResult
	case "DnsQuery":
		persistConfig = false
		var dnsResult NetworkDiagnosisResponse
		dnsResult, err = w.handleDnsQuery(cmd.Data)
		response.Type = "DnsQueryResponse"
		response.Data = dnsResult
	case "IcmpPing":
		persistConfig = false
		var icmpResult NetworkDiagnosisResponse
		icmpResult, err = w.handleIcmpPing(cmd.Data)
		response.Type = "IcmpPingResponse"
		response.Data = icmpResult

	case "SetProtocol", "SetProxy", "SetNodeSettings":
		persistConfig = false
		err = w.handleNodeSettings(cmd.Type, cmd.Data)
		response.Type = cmd.Type + "Response"

	default:
		persistConfig = false
		err = fmt.Errorf("未知命令类型: %s", cmd.Type)
		response.Type = "UnknownCommandResponse"
	}

	if persistConfig {
		if saveErr := saveConfig(); saveErr != nil {
			fmt.Printf("保存节点配置失败: %v\n", saveErr)
			if err == nil {
				err = fmt.Errorf("无法保存节点配置: %w", saveErr)
			}
		}
	}

	// 发送响应
	if err != nil {
		response.Success = false
		response.Message = err.Error()
	} else {
		response.Success = true
		response.Message = "OK"
	}

	w.sendCommandResponse(response, replyConn)
}

// Service 命令处理函数
func (w *WebSocketReporter) handleAddService(data interface{}) error {
	// 将 interface{} 转换为 JSON 再解析为具体类型
	jsonData, err := json.Marshal(data)
	if err != nil {
		return fmt.Errorf("序列化数据失败: %v", err)
	}

	// 预处理：将字符串格式的 duration 转换为纳秒数
	processedData, err := w.preprocessDurationFields(jsonData)
	if err != nil {
		return fmt.Errorf("预处理duration字段失败: %v", err)
	}

	var services []config.ServiceConfig
	if err := json.Unmarshal(processedData, &services); err != nil {
		return fmt.Errorf("解析服务配置失败: %v", err)
	}

	req := createServicesRequest{Data: services}
	return createServices(req)
}

func (w *WebSocketReporter) handleUpdateService(data interface{}) error {
	jsonData, err := json.Marshal(data)
	if err != nil {
		return fmt.Errorf("序列化数据失败: %v", err)
	}

	// 预处理：将字符串格式的 duration 转换为纳秒数
	processedData, err := w.preprocessDurationFields(jsonData)
	if err != nil {
		return fmt.Errorf("预处理duration字段失败: %v", err)
	}

	var services []config.ServiceConfig
	if err := json.Unmarshal(processedData, &services); err != nil {
		return fmt.Errorf("解析服务配置失败: %v", err)
	}

	req := updateServicesRequest{Data: services}
	return updateServices(req)
}

func (w *WebSocketReporter) handleDeleteService(data interface{}) error {
	jsonData, err := json.Marshal(data)
	if err != nil {
		return fmt.Errorf("序列化数据失败: %v", err)
	}

	var req deleteServicesRequest
	if err := json.Unmarshal(jsonData, &req); err != nil {
		return fmt.Errorf("解析删除请求失败: %v", err)
	}

	return deleteServices(req)
}

func (w *WebSocketReporter) handlePauseService(data interface{}) error {
	jsonData, err := json.Marshal(data)
	if err != nil {
		return fmt.Errorf("序列化数据失败: %v", err)
	}

	var req pauseServicesRequest
	if err := json.Unmarshal(jsonData, &req); err != nil {
		return fmt.Errorf("解析暂停请求失败: %v", err)
	}

	return pauseServices(req)
}

func (w *WebSocketReporter) handleResumeService(data interface{}) error {
	jsonData, err := json.Marshal(data)
	if err != nil {
		return fmt.Errorf("序列化数据失败: %v", err)
	}

	var req resumeServicesRequest
	if err := json.Unmarshal(jsonData, &req); err != nil {
		return fmt.Errorf("解析恢复请求失败: %v", err)
	}

	return resumeServices(req)
}

// Chain 命令处理函数
func (w *WebSocketReporter) handleAddChain(data interface{}) error {
	jsonData, err := json.Marshal(data)
	if err != nil {
		return fmt.Errorf("序列化数据失败: %v", err)
	}

	var chainConfig config.ChainConfig
	if err := json.Unmarshal(jsonData, &chainConfig); err != nil {
		return fmt.Errorf("解析链配置失败: %v", err)
	}

	req := createChainRequest{Data: chainConfig}
	return createChain(req)
}

func (w *WebSocketReporter) handleUpdateChain(data interface{}) error {
	jsonData, err := json.Marshal(data)
	if err != nil {
		return fmt.Errorf("序列化数据失败: %v", err)
	}

	// 对于更新操作，Java端发送的格式可能是: {"chain": "name", "data": {...}}
	var updateReq struct {
		Chain string             `json:"chain"`
		Data  config.ChainConfig `json:"data"`
	}

	// 尝试解析为更新请求格式
	if err := json.Unmarshal(jsonData, &updateReq); err != nil {
		// 如果失败，可能是直接的ChainConfig，从name字段获取chain名称
		var chainConfig config.ChainConfig
		if err := json.Unmarshal(jsonData, &chainConfig); err != nil {
			return fmt.Errorf("解析链配置失败: %v", err)
		}
		updateReq.Chain = chainConfig.Name
		updateReq.Data = chainConfig
	}

	req := updateChainRequest{
		Chain: updateReq.Chain,
		Data:  updateReq.Data,
	}
	return updateChain(req)
}

func (w *WebSocketReporter) handleDeleteChain(data interface{}) error {
	jsonData, err := json.Marshal(data)
	if err != nil {
		return fmt.Errorf("序列化数据失败: %v", err)
	}

	// 删除操作可能是: {"chain": "name"} 或者直接是链名称字符串
	var deleteReq deleteChainRequest

	// 尝试解析为删除请求格式
	if err := json.Unmarshal(jsonData, &deleteReq); err != nil {
		// 如果失败，可能是字符串格式的名称
		var chainName string
		if err := json.Unmarshal(jsonData, &chainName); err != nil {
			return fmt.Errorf("解析链删除请求失败: %v", err)
		}
		deleteReq.Chain = chainName
	}

	return deleteChain(deleteReq)
}

// Limiter 命令处理函数
func (w *WebSocketReporter) handleAddLimiter(data interface{}) error {
	jsonData, err := json.Marshal(data)
	if err != nil {
		return fmt.Errorf("序列化数据失败: %v", err)
	}

	var limiterConfig config.LimiterConfig
	if err := json.Unmarshal(jsonData, &limiterConfig); err != nil {
		return fmt.Errorf("解析限流器配置失败: %v", err)
	}

	req := createLimiterRequest{Data: limiterConfig}
	return createLimiter(req)
}

func (w *WebSocketReporter) handleUpdateLimiter(data interface{}) error {
	jsonData, err := json.Marshal(data)
	if err != nil {
		return fmt.Errorf("序列化数据失败: %v", err)
	}

	// 对于更新操作，Java端发送的格式可能是: {"limiter": "name", "data": {...}}
	var updateReq struct {
		Limiter string               `json:"limiter"`
		Data    config.LimiterConfig `json:"data"`
	}

	// 尝试解析为更新请求格式
	if err := json.Unmarshal(jsonData, &updateReq); err != nil {
		// 如果失败，可能是直接的LimiterConfig，从name字段获取limiter名称
		var limiterConfig config.LimiterConfig
		if err := json.Unmarshal(jsonData, &limiterConfig); err != nil {
			return fmt.Errorf("解析限流器配置失败: %v", err)
		}
		updateReq.Limiter = limiterConfig.Name
		updateReq.Data = limiterConfig
	}

	req := updateLimiterRequest{
		Limiter: updateReq.Limiter,
		Data:    updateReq.Data,
	}
	return updateLimiter(req)
}

func (w *WebSocketReporter) handleAddCLimiter(data interface{}) error {
	jsonData, err := json.Marshal(data)
	if err != nil {
		return fmt.Errorf("序列化数据失败: %v", err)
	}

	var limiterConfig config.LimiterConfig
	if err := json.Unmarshal(jsonData, &limiterConfig); err != nil {
		return fmt.Errorf("解析连接限制器配置失败: %v", err)
	}

	req := createCLimiterRequest{Data: limiterConfig}
	return createCLimiter(req)
}

func (w *WebSocketReporter) handleUpdateCLimiter(data interface{}) error {
	jsonData, err := json.Marshal(data)
	if err != nil {
		return fmt.Errorf("序列化数据失败: %v", err)
	}

	var updateReq struct {
		Limiter string               `json:"limiter"`
		Data    config.LimiterConfig `json:"data"`
	}

	if err := json.Unmarshal(jsonData, &updateReq); err != nil {
		var limiterConfig config.LimiterConfig
		if err := json.Unmarshal(jsonData, &limiterConfig); err != nil {
			return fmt.Errorf("解析连接限制器配置失败: %v", err)
		}
		updateReq.Limiter = limiterConfig.Name
		updateReq.Data = limiterConfig
	}

	req := updateCLimiterRequest{Limiter: updateReq.Limiter, Data: updateReq.Data}
	return updateCLimiter(req)
}

func (w *WebSocketReporter) handleDeleteCLimiter(data interface{}) error {
	jsonData, err := json.Marshal(data)
	if err != nil {
		return fmt.Errorf("序列化数据失败: %v", err)
	}

	var deleteReq deleteCLimiterRequest

	if err := json.Unmarshal(jsonData, &deleteReq); err != nil {
		var limiterName string
		if err := json.Unmarshal(jsonData, &limiterName); err != nil {
			return fmt.Errorf("解析连接限制器删除请求失败: %v", err)
		}
		deleteReq.Limiter = limiterName
	}

	return deleteCLimiter(deleteReq)
}

func (w *WebSocketReporter) handleDeleteLimiter(data interface{}) error {
	jsonData, err := json.Marshal(data)
	if err != nil {
		return fmt.Errorf("序列化数据失败: %v", err)
	}

	// 删除操作可能是: {"limiter": "name"} 或者直接是限流器名称字符串
	var deleteReq deleteLimiterRequest

	// 尝试解析为删除请求格式
	if err := json.Unmarshal(jsonData, &deleteReq); err != nil {
		// 如果失败，可能是字符串格式的名称
		var limiterName string
		if err := json.Unmarshal(jsonData, &limiterName); err != nil {
			return fmt.Errorf("解析限流器删除请求失败: %v", err)
		}
		deleteReq.Limiter = limiterName
	}

	return deleteLimiter(deleteReq)
}

type nodeSettingsRequest struct {
	HTTP     *int    `json:"http"`
	TLS      *int    `json:"tls"`
	SOCKS    *int    `json:"socks"`
	SS       *int    `json:"ss"`
	Proxy    *string `json:"proxy"`
	Revision *int64  `json:"revision"`
}

var nodeSettingsMu sync.Mutex

func (w *WebSocketReporter) handleNodeSettings(command string, input interface{}) error {
	body, err := json.Marshal(input)
	if err != nil {
		return err
	}
	var request nodeSettingsRequest
	if err := json.Unmarshal(body, &request); err != nil {
		return fmt.Errorf("解析节点设置失败: %w", err)
	}
	if command == "SetProtocol" {
		request.Proxy = nil
	} else if command == "SetProxy" {
		if request.Proxy == nil {
			return fmt.Errorf("缺少代理设置")
		}
		request = nodeSettingsRequest{Proxy: request.Proxy, Revision: request.Revision}
	}

	nodeSettingsMu.Lock()
	defer nodeSettingsMu.Unlock()

	path := "config.json"
	existing, err := os.ReadFile(path)
	if err != nil {
		return err
	}
	var fields map[string]json.RawMessage
	if err := json.Unmarshal(existing, &fields); err != nil {
		return err
	}
	if fields == nil {
		return fmt.Errorf("config.json 必须为 JSON 对象")
	}

	if request.Revision != nil {
		var current int64
		if old := fields["settingsRevision"]; old != nil {
			if err := json.Unmarshal(old, &current); err != nil {
				return fmt.Errorf("解析节点设置版本失败: %w", err)
			}
		}
		if *request.Revision <= current {
			return fmt.Errorf("节点设置版本已更新，请重新连接后再保存")
		}
		fields["settingsRevision"] = json.RawMessage(strconv.FormatInt(*request.Revision, 10))
	}

	protocolChanges := []struct {
		key   string
		value *int
	}{
		{"http", request.HTTP},
		{"tls", request.TLS},
		{"socks", request.SOCKS},
		{"ss", request.SS},
	}
	flags := make([]int, len(protocolChanges))
	protocolChanged := false
	for i, change := range protocolChanges {
		if change.value != nil {
			value := *change.value
			if value != 0 && value != 1 {
				return fmt.Errorf("%s 取值必须为0或1", change.key)
			}
			fields[change.key] = json.RawMessage(strconv.Itoa(value))
			protocolChanged = true
		}
		if old := fields[change.key]; old != nil {
			if err := json.Unmarshal(old, &flags[i]); err != nil {
				return fmt.Errorf("解析 %s 设置失败: %w", change.key, err)
			}
		}
	}

	var proxy string
	proxyChanged := false
	if request.Proxy != nil {
		proxy = strings.TrimSpace(*request.Proxy)
		var previousProxy string
		if old := fields["proxy"]; old != nil {
			if err := json.Unmarshal(old, &previousProxy); err != nil {
				return fmt.Errorf("解析现有代理设置失败: %w", err)
			}
		}
		proxyChanged = proxy != strings.TrimSpace(previousProxy)
	}
	if proxyChanged {
		testDialer, err := panelproxy.New(proxy)
		if err != nil {
			return err
		}
		dial := (&net.Dialer{}).DialContext
		if testDialer != nil {
			defer testDialer.Close()
			dial = testDialer.DialContext
		}
		ctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
		defer cancel()
		u, err := url.Parse(w.url)
		if err != nil {
			return err
		}
		port := u.Port()
		if port == "" {
			port = "80"
			if u.Scheme == "wss" {
				port = "443"
			}
		}
		address := net.JoinHostPort(u.Hostname(), port)
		conn, err := dial(ctx, "tcp", address)
		if err != nil {
			return fmt.Errorf("使用新设置连接面板失败: %w", err)
		}
		conn.Close()
		if proxy == "" {
			delete(fields, "proxy")
		} else {
			fields["proxy"], _ = json.Marshal(proxy)
		}
	}

	if err := saveNodeSettings(path, fields); err != nil {
		return fmt.Errorf("写入config.json失败: %w", err)
	}
	if protocolChanged {
		service.SetProtocolBlock(flags[0], flags[1], flags[2], flags[3])
	}
	if proxyChanged {
		if err := service.SetReportProxy(proxy); err != nil {
			return err
		}
	}
	if proxyChanged || request.Revision != nil {
		// Reconnection confirms the saved settings even if the command reply did not arrive.
		w.connMutex.Lock()
		conn := w.conn
		w.connMutex.Unlock()
		if conn != nil {
			time.AfterFunc(time.Second, func() { conn.Close() })
		}
	}
	return nil
}

func saveNodeSettings(path string, fields map[string]json.RawMessage) error {
	file, err := os.CreateTemp(".", ".node-settings-*")
	if err != nil {
		return err
	}
	defer os.Remove(file.Name())
	defer file.Close()

	encoder := json.NewEncoder(file)
	encoder.SetIndent("", "  ")
	if err := encoder.Encode(fields); err != nil {
		return err
	}
	if err := file.Sync(); err != nil {
		return err
	}
	if err := file.Close(); err != nil {
		return err
	}
	return os.Rename(file.Name(), path)
}

// handleCall 处理服务端的call回调消息
func (w *WebSocketReporter) handleCall(data interface{}) error {
	// 解析call数据
	jsonData, err := json.Marshal(data)
	if err != nil {
		return fmt.Errorf("序列化call数据失败: %v", err)
	}

	// 可以根据call的具体内容进行不同的处理
	var callData map[string]interface{}
	if err := json.Unmarshal(jsonData, &callData); err != nil {
		return fmt.Errorf("解析call数据失败: %v", err)
	}

	fmt.Printf("收到服务端call回调: %v\n", callData)

	// 根据call的类型执行不同的操作
	if callType, exists := callData["type"]; exists {
		switch callType {
		case "ping":
			fmt.Printf("收到ping，发送pong回应\n")
			// 可以在这里发送pong响应
		case "info_request":
			fmt.Printf("服务端请求额外信息\n")
			// 可以在这里发送额外的系统信息
		case "command":
			fmt.Printf("服务端发送执行命令\n")
			// 可以在这里执行特定命令
		default:
			fmt.Printf("未知的call类型: %v\n", callType)
		}
	}

	// 简单返回成功，表示call已被处理
	return nil
}

// sendResponse 发送响应消息到服务端
func (w *WebSocketReporter) sendResponse(response CommandResponse) {
	w.sendCommandResponse(response, nil)
}

func (w *WebSocketReporter) sendCommandResponse(response CommandResponse, replyConn *websocket.Conn) {
	w.connMutex.Lock()
	defer w.connMutex.Unlock()

	if w.conn == nil || !w.connected || (replyConn != nil && w.conn != replyConn) {
		fmt.Printf("无法发送响应：连接未建立\n")
		return
	}

	jsonData, err := json.Marshal(response)
	if err != nil {
		fmt.Printf("序列化响应失败: %v\n", err)
		return
	}

	var messageData []byte

	// 如果有加密器，则加密数据
	if w.aesCrypto != nil {
		encryptedData, err := w.aesCrypto.Encrypt(jsonData)
		if err != nil {
			fmt.Printf("加密响应失败，发送原始数据: %v\n", err)
			messageData = jsonData
		} else {
			// 创建加密消息包装器
			encryptedMessage := map[string]interface{}{
				"encrypted": true,
				"data":      encryptedData,
				"timestamp": time.Now().Unix(),
			}
			messageData, err = json.Marshal(encryptedMessage)
			if err != nil {
				fmt.Printf("序列化加密响应失败，发送原始数据: %v\n", err)
				messageData = jsonData
			}
		}
	} else {
		messageData = jsonData
	}

	// 检查消息大小，如果超过10MB则记录警告
	if len(messageData) > 10*1024*1024 {
		fmt.Printf("响应消息过大 (%.2f MB)，可能会被拒绝\n", float64(len(messageData))/(1024*1024))
	}

	// 设置较长的写入超时，以应对大消息
	timeout := 5 * time.Second
	if len(messageData) > 1024*1024 {
		timeout = 30 * time.Second
	}

	w.conn.SetWriteDeadline(time.Now().Add(timeout))
	if err := w.conn.WriteMessage(websocket.TextMessage, messageData); err != nil {
		fmt.Printf("发送响应失败: %v\n", err)
		w.connected = false
	}
}

// sendErrorResponse 发送错误响应
func (w *WebSocketReporter) sendErrorResponse(responseType, message string) {
	response := CommandResponse{
		Type:    responseType,
		Success: false,
		Message: message,
	}
	w.sendResponse(response)
}

// OSInfo 操作系统信息（发行版、版本、内核、架构、虚拟化）
type OSInfo struct {
	Name           string
	Version        string
	Kernel         string
	Arch           string
	Virtualization string
}

var (
	osInfoOnce  sync.Once
	osInfoCache OSInfo
)

// getOSInfo 获取操作系统信息。这些信息运行期间不会变化，而系统信息每秒上报一次，
// 所以只在第一次调用时读取并缓存，避免每次上报都去读 /etc/os-release、执行系统调用
func getOSInfo() OSInfo {
	osInfoOnce.Do(func() {
		osInfoCache = OSInfo{Name: runtime.GOOS, Arch: runtime.GOARCH}
		info, err := host.Info()
		if err != nil || info == nil {
			osInfoCache.Virtualization = detectVirtualization("", "")
		} else {
			if info.Platform != "" {
				osInfoCache.Name = info.Platform
			}
			osInfoCache.Version = info.PlatformVersion
			osInfoCache.Kernel = info.KernelVersion
			if info.KernelArch != "" {
				osInfoCache.Arch = info.KernelArch
			}
			// gopsutil 能识别的平台有限，交给 detectVirtualization 按多种方式综合判断
			osInfoCache.Virtualization = detectVirtualization(info.VirtualizationSystem, info.VirtualizationRole)
		}
		// Linux 发行版优先按 /etc/os-release 识别（见 sysinfo_detect.go），版本也取自同一处，避免名称和版本来自不同的判断
		if runtime.GOOS == "linux" {
			if name, version, ok := detectLinuxRelease(); ok {
				gopsutilPlatform, gopsutilVersion := osInfoCache.Name, osInfoCache.Version
				osInfoCache.Name = name
				osInfoCache.Version = refineVersion(name, version, gopsutilPlatform, gopsutilVersion)
			}
		}
	})
	return osInfoCache
}

var (
	bootTimeOnce  sync.Once
	bootTimeCache uint64
)

// getBootTime 开机时间运行期间不变，读一次缓存；读不到时为 0，面板按没有开机时间处理
func getBootTime() uint64 {
	bootTimeOnce.Do(func() {
		if t, err := host.BootTime(); err == nil {
			bootTimeCache = t
		}
	})
	return bootTimeCache
}

// getUptime 获取系统开机时间（秒）
func getUptime() uint64 {
	uptime, err := host.Uptime()
	if err != nil {
		return 0
	}
	return uptime
}

// getNetworkStats 获取网络统计信息
func getNetworkStats() *NetworkStats {
	var stats NetworkStats

	ioCounters, err := psnet.IOCounters(true)
	if err != nil {
		fmt.Printf("获取网络统计失败: %v\n", err)
		return nil
	}

	// Linux 只统计物理网卡（虚拟网卡会重复计算，见 sysinfo_detect.go）；其它系统沿用原来的做法，跳过回环接口
	var counted map[string]bool
	if runtime.GOOS == "linux" {
		names := make([]string, 0, len(ioCounters))
		for _, io := range ioCounters {
			names = append(names, io.Name)
		}
		counted = selectTrafficInterfaces(names, isPhysicalInterface, interfaceMaster)
	}
	hasCounters := false
	for _, io := range ioCounters {
		if counted != nil {
			if !counted[io.Name] {
				continue
			}
		} else if io.Name == "lo" || strings.HasPrefix(io.Name, "lo") {
			continue
		}

		hasCounters = true
		stats.BytesReceived += io.BytesRecv
		stats.BytesTransmitted += io.BytesSent
	}

	if !hasCounters {
		return nil
	}
	return &stats
}

// getCPUInfo 获取CPU信息
func getCPUInfo() CPUInfo {
	var cpuInfo CPUInfo

	// 按相邻采样的 CPU 时间差计算使用率，避免每次上报前阻塞一秒。
	percentages, err := cpu.Percent(0, false)
	if err == nil && len(percentages) > 0 {
		cpuInfo.Usage = percentages[0]
	}

	cpuInfo.Model = getCPUModel()

	return cpuInfo
}

var (
	cpuModelOnce  sync.Once
	cpuModelCache string
)

// getCPUModel CPU 型号运行期间不会变，只在第一次读取并缓存（取不到时还要调用 lscpu，避免重复执行）。
// 先用 gopsutil 的结果；它在 ARM 上认不出的核心显示 Undefined、其它厂商为空，这时依次改用 lscpu、设备树里的开发板型号
func getCPUModel() string {
	cpuModelOnce.Do(func() {
		fromGopsutil := func() string {
			if info, err := cpu.Info(); err == nil && len(info) > 0 {
				return info[0].ModelName
			}
			return ""
		}
		if runtime.GOOS != "linux" {
			cpuModelCache = pickCPUModel(fromGopsutil)
			return
		}
		cpuModelCache = pickCPUModel(fromGopsutil, lscpuModel, deviceTreeModel)
	})
	return cpuModelCache
}

// getMemoryInfo 获取内存信息
func getMemoryInfo() MemoryInfo {
	var memInfo MemoryInfo

	vmStat, err := mem.VirtualMemory()
	if err != nil {
		return memInfo
	}

	memInfo.Usage = vmStat.UsedPercent
	memInfo.Total = vmStat.Total
	memInfo.Used = vmStat.Used
	memInfo.Available = vmStat.Available

	return memInfo
}

// getStorageInfo 获取根文件系统使用率。
func getStorageInfo() StorageInfo {
	storageInfo := StorageInfo{}

	usage, err := disk.Usage("/")
	if err != nil {
		return storageInfo
	}

	storageInfo.Usage = usage.UsedPercent
	storageInfo.Total = usage.Total
	storageInfo.Used = usage.Used
	storageInfo.Free = usage.Free
	return storageInfo
}

// StartWebSocketReporterWithConfig 使用配置字段启动WebSocket报告器
func StartWebSocketReporterWithConfig(addr string, secret string, http int, tls int, socks int, ss int, version string) *WebSocketReporter {

	reporter := newPanelReporter(addr, secret, version)
	reporter.Start()
	return reporter
}

func newPanelReporter(addr, secret, version string) *WebSocketReporter {
	if !strings.Contains(addr, "://") {
		addr = "http://" + addr
	}
	wsOrigin := addr
	if strings.HasPrefix(addr, "http") {
		wsOrigin = "ws" + strings.TrimPrefix(addr, "http")
	}
	query := url.Values{"type": {"1"}, "secret": {secret}, "version": {version}}
	reporter := NewWebSocketReporter(wsOrigin+"/systeminfo?"+query.Encode(), secret)
	reporter.discoverEndpoint = true
	return reporter
}

// handleTcpPing 处理TCP ping诊断命令
func (w *WebSocketReporter) handleTcpPing(data interface{}) (TcpPingResponse, error) {
	jsonData, err := json.Marshal(data)
	if err != nil {
		return TcpPingResponse{}, fmt.Errorf("序列化TCP ping数据失败: %v", err)
	}

	var req TcpPingRequest
	if err := json.Unmarshal(jsonData, &req); err != nil {
		return TcpPingResponse{}, fmt.Errorf("解析TCP ping请求失败: %v", err)
	}

	// 验证IP地址格式
	if net.ParseIP(req.IP) == nil && !isValidHostname(req.IP) {
		return TcpPingResponse{
			IP:           req.IP,
			Port:         req.Port,
			Success:      false,
			ErrorMessage: "无效的IP地址或主机名",
			RequestId:    req.RequestId,
		}, nil
	}

	// 验证端口范围
	if req.Port <= 0 || req.Port > 65535 {
		return TcpPingResponse{
			IP:           req.IP,
			Port:         req.Port,
			Success:      false,
			ErrorMessage: "无效的端口号，范围应为1-65535",
			RequestId:    req.RequestId,
		}, nil
	}

	// 设置默认值
	if req.Count <= 0 {
		req.Count = 5
	}
	if req.Timeout <= 0 {
		req.Timeout = 5000 // 默认5秒超时
	}

	// 执行TCP ping操作
	avgTime, packetLoss, attempts, err := tcpPingHost(req.IP, req.Port, req.Count, req.Timeout)

	response := TcpPingResponse{
		IP:        req.IP,
		Port:      req.Port,
		RequestId: req.RequestId,
		Attempts:  attempts,
	}

	if err != nil {
		response.Success = false
		response.ErrorMessage = err.Error()
	} else {
		response.Success = true
		response.AverageTime = avgTime
		response.PacketLoss = packetLoss
	}

	return response, nil
}

// runDiagnosisCommand 是 Traceroute/MTR/DNS 查询/ICMP Ping 共用的执行骨架：校验目标地址、
// 起一个带超时的 exec.CommandContext（由 buildCmd 决定具体命令与参数，不经过 shell 解释，
// 不存在命令注入风险），原样返回命令的原始文本输出，不做结构化解析（不同系统/版本输出差异大，
// 解析容易出错，等宽字体原样展示即可，这也是多数公开 Looking Glass 工具的做法）。
func (w *WebSocketReporter) runDiagnosisCommand(
	data interface{},
	timeout time.Duration,
	notInstalledMsg string,
	timeoutMsg string,
	buildCmd func(ctx context.Context, host string, maxHops int) *exec.Cmd,
) (NetworkDiagnosisResponse, error) {
	jsonData, err := json.Marshal(data)
	if err != nil {
		return NetworkDiagnosisResponse{}, fmt.Errorf("序列化诊断请求数据失败: %v", err)
	}

	var req NetworkDiagnosisRequest
	if err := json.Unmarshal(jsonData, &req); err != nil {
		return NetworkDiagnosisResponse{}, fmt.Errorf("解析诊断请求失败: %v", err)
	}

	req.Host = strings.TrimSpace(req.Host)
	if req.Host == "" {
		return NetworkDiagnosisResponse{Success: false, ErrorMessage: "目标地址不能为空", RequestId: req.RequestId}, nil
	}
	if len(req.Host) > 253 {
		return NetworkDiagnosisResponse{Host: req.Host, Success: false, ErrorMessage: "目标地址过长", RequestId: req.RequestId}, nil
	}
	if net.ParseIP(req.Host) == nil && !isValidHostname(req.Host) {
		return NetworkDiagnosisResponse{Host: req.Host, Success: false, ErrorMessage: "无效的IP地址或主机名", RequestId: req.RequestId}, nil
	}

	if req.MaxHops <= 0 || req.MaxHops > 64 {
		req.MaxHops = 20
	}

	// 面板通过 WebSocketServer.send_msg 同步等待响应，这里的超时必须比 Java 侧的等待窗口
	// 留出安全余量提前结束，否则命令跑完时响应早已被面板判定超时丢弃。
	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	defer cancel()

	cmd := buildCmd(ctx, req.Host, req.MaxHops)
	output, runErr := cmd.CombinedOutput()
	response := NetworkDiagnosisResponse{
		Host:      req.Host,
		RequestId: req.RequestId,
		Output:    string(output),
	}

	if runErr != nil {
		if ctx.Err() == context.DeadlineExceeded {
			response.Success = false
			response.ErrorMessage = timeoutMsg
			return response, nil
		}
		if _, ok := runErr.(*exec.ExitError); !ok {
			// 命令本身没找到/无法执行（例如节点未安装对应工具），而不是命令跑完后返回非0退出码
			response.Success = false
			response.ErrorMessage = notInstalledMsg
			return response, nil
		}
		// Keep partial output available, while reporting the command's failed exit status.
		response.ErrorMessage = fmt.Sprintf("诊断命令执行失败：%v", runErr)
		return response, nil
	}

	response.Success = true
	if strings.TrimSpace(response.Output) == "" {
		response.Success = false
		response.ErrorMessage = "未获取到诊断输出"
	}
	return response, nil
}

// handleTraceroute 路由跟踪：调用系统自带的 traceroute（Linux/macOS）或 tracert（Windows）
func (w *WebSocketReporter) handleTraceroute(data interface{}) (NetworkDiagnosisResponse, error) {
	return w.runDiagnosisCommand(data, 18*time.Second,
		"此节点未安装 traceroute 工具，请先在节点上安装（如 apt install traceroute / yum install traceroute）",
		"路由跟踪超时",
		func(ctx context.Context, host string, maxHops int) *exec.Cmd {
			if runtime.GOOS == "windows" {
				return exec.CommandContext(ctx, "tracert", "-h", fmt.Sprintf("%d", maxHops), "-w", "2000", host)
			}
			// -q 1（每跳只探测一次）用于把最坏情况耗时控制在超时窗口内，命中的路由跳数不受影响
			return exec.CommandContext(ctx, "traceroute", "-m", fmt.Sprintf("%d", maxHops), "-q", "1", "-w", "2", host)
		})
}

// handleMtr 持续路由质量检测：调用系统自带的 mtr（仅 Linux/macOS，报告模式，跑固定几轮后退出）
func (w *WebSocketReporter) handleMtr(data interface{}) (NetworkDiagnosisResponse, error) {
	if runtime.GOOS == "windows" {
		// Windows 没有对应的 mtr 工具，其替代品 pathping 默认耗时远超请求等待窗口，
		// 与其让请求必然超时，不如直接给出明确提示
		return NetworkDiagnosisResponse{Success: false, ErrorMessage: "Windows 节点不支持 MTR，请改用 Traceroute"}, nil
	}
	return w.runDiagnosisCommand(data, 18*time.Second,
		"此节点未安装 mtr 工具，请先在节点上安装（如 apt install mtr-tiny / yum install mtr）",
		"MTR 检测超时",
		func(ctx context.Context, host string, maxHops int) *exec.Cmd {
			return exec.CommandContext(ctx, "mtr", "--report", "--report-cycles", "3", "--no-dns", "--max-ttl", fmt.Sprintf("%d", maxHops), host)
		})
}

// handleDnsQuery DNS 解析查询：调用系统自带的 nslookup（Windows/Linux/macOS 均自带）
func (w *WebSocketReporter) handleDnsQuery(data interface{}) (NetworkDiagnosisResponse, error) {
	return w.runDiagnosisCommand(data, 8*time.Second,
		"此节点未安装 nslookup 工具",
		"DNS 查询超时",
		func(ctx context.Context, host string, _ int) *exec.Cmd {
			return exec.CommandContext(ctx, "nslookup", host)
		})
}

// handleIcmpPing 真实 ICMP Ping（区别于 TcpPing 的 TCP 连通性测试）：调用系统自带的 ping，
// 不同系统的超时参数单位不同（Linux 秒/macOS 与 Windows 毫秒），按 GOOS 区分
func (w *WebSocketReporter) handleIcmpPing(data interface{}) (NetworkDiagnosisResponse, error) {
	const count = "10"
	return w.runDiagnosisCommand(data, 12*time.Second,
		"此节点未安装 ping 工具",
		"ICMP Ping 超时",
		func(ctx context.Context, host string, _ int) *exec.Cmd {
			switch runtime.GOOS {
			case "windows":
				// Windows 逐包等待，十次无响应也要在 12 秒内完成。
				return exec.CommandContext(ctx, "ping", "-n", count, "-w", "1000", host)
			case "darwin":
				return exec.CommandContext(ctx, "ping", "-c", count, "-W", "2000", host)
			default:
				return exec.CommandContext(ctx, "ping", "-c", count, "-W", "2", host)
			}
		})
}

// tcpPingHost 执行TCP连接测试，返回平均连接时间、失败率，以及每一次连接尝试的明细
func tcpPingHost(ip string, port int, count int, timeoutMs int) (float64, float64, []PingAttempt, error) {
	var totalTime float64
	var successCount int
	attempts := make([]PingAttempt, 0, count)

	timeout := time.Duration(timeoutMs) * time.Millisecond

	// 使用net.JoinHostPort来正确处理IPv4、IPv6和域名
	// 它会自动为IPv6地址添加方括号
	target := net.JoinHostPort(ip, fmt.Sprintf("%d", port))

	fmt.Printf("开始TCP ping测试: %s，次数: %d，超时: %dms\n", target, count, timeoutMs)

	// 如果是域名，先解析一次DNS，避免每次连接都重新解析导致延迟累加
	if net.ParseIP(ip) == nil {
		// 是域名，需要解析
		fmt.Printf("检测到域名，正在解析DNS...\n")
		dnsStart := time.Now()

		ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
		addrs, err := net.DefaultResolver.LookupHost(ctx, ip)
		cancel()
		dnsDuration := time.Since(dnsStart)

		if err != nil {
			return 0, 100.0, nil, fmt.Errorf("DNS解析失败: %v", err)
		}
		if len(addrs) == 0 {
			return 0, 100.0, nil, fmt.Errorf("DNS解析未返回任何IP地址")
		}

		fmt.Printf("DNS解析完成 (%.2fms)，解析到 %d 个IP: %v\n",
			dnsDuration.Seconds()*1000, len(addrs), addrs)

		// 使用第一个解析到的IP进行测试
		target = net.JoinHostPort(addrs[0], fmt.Sprintf("%d", port))
		fmt.Printf("使用IP地址进行测试: %s\n", target)
	} else {
		fmt.Printf("使用IP地址进行测试: %s\n", target)
	}

	for i := 0; i < count; i++ {
		start := time.Now()

		// 创建带超时的TCP连接
		conn, err := net.DialTimeout("tcp", target, timeout)

		elapsed := time.Since(start)
		elapsedMs := elapsed.Seconds() * 1000

		if err != nil {
			fmt.Printf("  第%d次连接失败: %v (%.2fms)\n", i+1, err, elapsedMs)
			attempts = append(attempts, PingAttempt{Seq: i + 1, Success: false, Error: err.Error()})
		} else {
			fmt.Printf("  第%d次连接成功: %.2fms\n", i+1, elapsedMs)
			conn.Close()
			totalTime += elapsedMs
			successCount++
			attempts = append(attempts, PingAttempt{Seq: i + 1, Success: true, TimeMs: elapsedMs})
		}

		// 如果不是最后一次，等待一下再进行下次测试
		if i < count-1 {
			time.Sleep(100 * time.Millisecond)
		}
	}

	if successCount == 0 {
		return 0, 100.0, attempts, fmt.Errorf("所有TCP连接尝试都失败")
	}

	avgTime := totalTime / float64(successCount)
	packetLoss := float64(count-successCount) / float64(count) * 100

	fmt.Printf("TCP ping完成: 平均连接时间 %.2fms，失败率 %.1f%%\n", avgTime, packetLoss)

	return avgTime, packetLoss, attempts, nil
}

// isValidHostname 验证主机名格式
func isValidHostname(hostname string) bool {
	if len(hostname) == 0 || len(hostname) > 253 {
		return false
	}

	// 诊断命令直接把主机名作为参数，-开头会被当成命令选项
	if hostname[0] == '-' {
		return false
	}

	// 简单的主机名验证
	for _, r := range hostname {
		if !((r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z') ||
			(r >= '0' && r <= '9') || r == '-' || r == '.') {
			return false
		}
	}

	return true
}

// preprocessDurationFields 预处理 JSON 数据中的 duration 字段
func (w *WebSocketReporter) preprocessDurationFields(jsonData []byte) ([]byte, error) {
	var rawData interface{}
	if err := json.Unmarshal(jsonData, &rawData); err != nil {
		return nil, err
	}

	// 递归处理 duration 字段
	processed := w.processDurationInData(rawData)

	return json.Marshal(processed)
}

// processDurationInData 递归处理数据中的 duration 字段
func (w *WebSocketReporter) processDurationInData(data interface{}) interface{} {
	switch v := data.(type) {
	case []interface{}:
		// 处理数组
		for i, item := range v {
			v[i] = w.processDurationInData(item)
		}
		return v
	case map[string]interface{}:
		// 处理对象
		for key, value := range v {
			if key == "selector" {
				// 处理 selector 对象中的 failTimeout
				if selectorObj, ok := value.(map[string]interface{}); ok {
					if failTimeoutVal, exists := selectorObj["failTimeout"]; exists {
						if failTimeoutStr, ok := failTimeoutVal.(string); ok {
							// 将字符串格式的 duration 转换为纳秒数
							if duration, err := time.ParseDuration(failTimeoutStr); err == nil {
								selectorObj["failTimeout"] = int64(duration)
							}
						}
					}
				}
			}
			v[key] = w.processDurationInData(value)
		}
		return v
	default:
		return v
	}
}
