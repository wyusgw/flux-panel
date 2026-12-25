package service

import (
	"bufio"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"os"
	"os/exec"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/go-gost/core/admission"
	"github.com/go-gost/core/handler"
	"github.com/go-gost/core/listener"
	"github.com/go-gost/core/logger"
	"github.com/go-gost/core/metrics"
	"github.com/go-gost/core/observer"
	"github.com/go-gost/core/observer/stats"
	"github.com/go-gost/core/recorder"
	"github.com/go-gost/core/service"
	ctxvalue "github.com/wyusgw/flux-panel/fluxnode/x/ctx"
	xnet "github.com/wyusgw/flux-panel/fluxnode/x/internal/net"
	xmetrics "github.com/wyusgw/flux-panel/fluxnode/x/metrics"
	xstats "github.com/wyusgw/flux-panel/fluxnode/x/observer/stats"
	"github.com/wyusgw/flux-panel/fluxnode/x/service/protodetect"
	"github.com/rs/xid"
)

type options struct {
	admission      admission.Admission
	recorders      []recorder.RecorderObject
	preUp          []string
	postUp         []string
	preDown        []string
	postDown       []string
	stats          stats.Stats
	observer       observer.Observer
	observerPeriod time.Duration
	logger         logger.Logger
}

const (
	blockHTTP uint32 = 1 << iota
	blockTLS
	blockSOCKS
	blockSS
)

var blockedProtocols atomic.Uint32

func SetProtocolBlock(httpOn int, tlsOn int, socksOn int, ssOn int) {
	var flags uint32
	if httpOn == 1 {
		flags |= blockHTTP
	}
	if tlsOn == 1 {
		flags |= blockTLS
	}
	if socksOn == 1 {
		flags |= blockSOCKS
	}
	if ssOn == 1 {
		flags |= blockSS
	}
	blockedProtocols.Store(flags)
}

type Option func(opts *options)

func AdmissionOption(admission admission.Admission) Option {
	return func(opts *options) {
		opts.admission = admission
	}
}

func RecordersOption(recorders ...recorder.RecorderObject) Option {
	return func(opts *options) {
		opts.recorders = recorders
	}
}

func PreUpOption(cmds []string) Option {
	return func(opts *options) {
		opts.preUp = cmds
	}
}

func PreDownOption(cmds []string) Option {
	return func(opts *options) {
		opts.preDown = cmds
	}
}

func PostUpOption(cmds []string) Option {
	return func(opts *options) {
		opts.postUp = cmds
	}
}

func PostDownOption(cmds []string) Option {
	return func(opts *options) {
		opts.postDown = cmds
	}
}

func StatsOption(stats stats.Stats) Option {
	return func(opts *options) {
		opts.stats = stats
	}
}

func ObserverOption(observer observer.Observer) Option {
	return func(opts *options) {
		opts.observer = observer
	}
}

func ObserverPeriodOption(period time.Duration) Option {
	return func(opts *options) {
		opts.observerPeriod = period
	}
}

func LoggerOption(logger logger.Logger) Option {
	return func(opts *options) {
		opts.logger = logger
	}
}

type defaultService struct {
	name                          string
	listener                      listener.Listener
	handler                       handler.Handler
	status                        *Status
	options                       options
	trafficMu                     sync.Mutex
	trafficStream                 string
	trafficSequence               uint64
	trafficSampleStart            int64
	trafficCheckpointFailed       bool
	lastTrafficIn, lastTrafficOut uint64
	connectionMu                  sync.Mutex
	retireMu                      sync.Mutex
	connections                   map[*net.Conn]context.CancelFunc
	retiring                      bool
	drained                       chan struct{}
	closeOnce                     sync.Once
	listenerCloseErr              error
}

func NewService(name string, ln listener.Listener, h handler.Handler, opts ...Option) service.Service {
	var options options
	for _, opt := range opts {
		opt(&options)
	}
	if counters, ok := options.stats.(*xstats.Stats); ok && options.observer != nil {
		counters.EnableTrafficSamples()
	}
	s := &defaultService{
		name:     name,
		listener: ln,
		handler:  h,
		options:  options,
		status: &Status{
			createTime: time.Now(),
			events:     make([]Event, 0, MaxEventSize),
			stats:      options.stats,
		},
	}
	s.setState(StateRunning)

	s.execCmds("pre-up", s.options.preUp)

	return s
}

func (s *defaultService) Addr() net.Addr {
	return s.listener.Addr()
}

func (s *defaultService) Serve() error {

	s.execCmds("post-up", s.options.postUp)
	s.setState(StateReady)
	s.status.addEvent(Event{
		Time:    time.Now(),
		Message: fmt.Sprintf("service %s is listening on %s", s.name, s.listener.Addr()),
	})

	s.trafficMu.Lock()
	if s.trafficSampleStart == 0 {
		s.trafficSampleStart = time.Now().UnixMilli()
	}
	s.trafficMu.Unlock()
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()

	if s.status.Stats() != nil {
		statsCtx, stopStats := context.WithCancel(context.Background())
		defer stopStats()
		go s.observeStats(statsCtx)
	}

	if v := xmetrics.GetGauge(
		xmetrics.MetricServicesGauge,
		metrics.Labels{}); v != nil {
		v.Inc()
		defer v.Dec()
	}

	var wg sync.WaitGroup
	defer wg.Wait()

	var tempDelay time.Duration
	for {
		conn, e := s.listener.Accept()
		if e != nil {

			// TODO: remove Temporary checking
			if ne, ok := e.(net.Error); ok && ne.Temporary() {
				if tempDelay == 0 {
					tempDelay = 1 * time.Second
				} else {
					tempDelay *= 2
				}
				if max := 5 * time.Second; tempDelay > max {
					tempDelay = max
				}

				s.setState(StateFailed)

				s.options.logger.Warnf("accept: %v, retrying in %v", e, tempDelay)
				time.Sleep(tempDelay)
				continue
			}
			s.setState(StateClosed)

			if !errors.Is(e, net.ErrClosed) {
				s.options.logger.Errorf("accept: %v", e)
			}

			return e
		}

		if tempDelay > 0 {
			tempDelay = 0
			s.setState(StateReady)
		}

		clientAddr := conn.RemoteAddr().String()
		if ca, ok := conn.(xnet.ClientAddr); ok {
			if addr := ca.ClientAddr(); addr != nil {
				clientAddr = addr.String()
			}
		}
		clientIP := clientAddr
		if h, _, _ := net.SplitHostPort(clientAddr); h != "" {
			clientIP = h
		}

		sid := xid.New().String()
		ctx := ctxvalue.ContextWithSid(ctx, ctxvalue.Sid(sid))
		ctx = ctxvalue.ContextWithClientAddr(ctx, ctxvalue.ClientAddr(clientAddr))
		ctx = ctxvalue.ContextWithHash(ctx, &ctxvalue.Hash{Source: clientIP})

		log := s.options.logger.WithFields(map[string]any{
			"sid": sid,
		})

		for _, rec := range s.options.recorders {
			if rec.Record == recorder.RecorderServiceClientAddress {
				if err := rec.Recorder.Record(ctx, []byte(clientIP)); err != nil {
					log.Errorf("record %s: %v", rec.Record, err)
				}
				break
			}
		}
		if s.options.admission != nil &&
			!s.options.admission.Admit(ctx, clientAddr) {
			conn.Close()
			log.Debugf("admission: %s is denied", clientAddr)
			continue
		}

		connCtx, cancelConn := context.WithCancel(ctx)
		if !s.trackConnection(&conn, cancelConn) {
			cancelConn()
			conn.Close()
			continue
		}
		wg.Add(1)

		go func(original *net.Conn, conn net.Conn) {
			defer wg.Done()
			defer s.releaseConnection(original)
			defer cancelConn()

			if v := xmetrics.GetCounter(xmetrics.MetricServiceRequestsCounter,
				metrics.Labels{"service": s.name, "client": clientIP}); v != nil {
				v.Inc()
			}

			if v := xmetrics.GetGauge(xmetrics.MetricServiceRequestsInFlightGauge,
				metrics.Labels{"service": s.name, "client": clientIP}); v != nil {
				v.Inc()
				defer v.Dec()
			}

			start := time.Now()
			if v := xmetrics.GetObserver(xmetrics.MetricServiceRequestsDurationObserver,
				metrics.Labels{"service": s.name}); v != nil {
				defer func() {
					v.Observe(float64(time.Since(start).Seconds()))
				}()
			}

			if blockedProtocols.Load() != 0 {
				conn = wrapConnPDetection(conn, protodetect.IsRelayHandler(s.handler))
			}

			if err := s.handler.Handle(connCtx, conn); err != nil {
				log.Error(err)
				if v := xmetrics.GetCounter(xmetrics.MetricServiceHandlerErrorsCounter,
					metrics.Labels{"service": s.name, "client": clientIP}); v != nil {
					v.Inc()
				}
				if sts := s.status.stats; sts != nil {
					sts.Add(stats.KindTotalErrs, 1)
				}
			}
		}(&conn, conn)
	}
}

func (s *defaultService) trackConnection(conn *net.Conn, cancel context.CancelFunc) bool {
	s.connectionMu.Lock()
	defer s.connectionMu.Unlock()
	if s.retiring {
		return false
	}
	if s.connections == nil {
		s.connections = make(map[*net.Conn]context.CancelFunc)
	}
	s.connections[conn] = cancel
	return true
}

func (s *defaultService) releaseConnection(conn *net.Conn) {
	s.connectionMu.Lock()
	defer s.connectionMu.Unlock()
	delete(s.connections, conn)
	if s.drained != nil && len(s.connections) == 0 {
		close(s.drained)
		s.drained = nil
	}
}

// Retire stops a deployment and commits its final traffic checkpoint before it can be removed.
func (s *defaultService) Retire() error {
	finish, err := s.PrepareRetire()
	if err != nil {
		return err
	}
	return finish(true)
}

// PrepareRetire drains active connections and saves their counters while keeping the listener open for rollback.
func (s *defaultService) PrepareRetire() (func(bool) error, error) {
	s.retireMu.Lock()
	if err := s.checkpointTraffic(); err != nil {
		s.retireMu.Unlock()
		return nil, err
	}
	finish := func(commit bool) error {
		defer s.retireMu.Unlock()
		if commit {
			return s.closeResources()
		}
		s.connectionMu.Lock()
		s.retiring = false
		s.connectionMu.Unlock()
		return nil
	}
	if err := s.drainConnections(); err != nil {
		_ = finish(false)
		return nil, err
	}
	if err := s.checkpointTraffic(); err != nil {
		_ = finish(false)
		return nil, err
	}
	return finish, nil
}

// PreparePause checks storage while established connections can still run. The
// caller commits the paused configuration before invoking the returned function.
func (s *defaultService) PreparePause() (func(bool) error, error) {
	s.retireMu.Lock()
	if err := s.checkpointTraffic(); err != nil {
		s.retireMu.Unlock()
		return nil, err
	}
	if outbox := trafficReports; outbox != nil && s.status.Stats() != nil && s.options.observer != nil {
		if err := outbox.checkWritable(); err != nil {
			s.retireMu.Unlock()
			return nil, fmt.Errorf("检查流量补送目录失败: %w", err)
		}
	}
	return func(commit bool) error {
		defer s.retireMu.Unlock()
		if !commit {
			return nil
		}
		return errors.Join(s.drainConnections(), s.closeResources(), s.checkpointTraffic())
	}, nil
}

// FlushPausedTraffic retries a failed final checkpoint on the paused instance.
func (s *defaultService) FlushPausedTraffic() error {
	s.retireMu.Lock()
	defer s.retireMu.Unlock()
	if err := s.drainConnections(); err != nil {
		return err
	}
	return s.checkpointTraffic()
}

func (s *defaultService) drainConnections() error {
	s.connectionMu.Lock()
	s.retiring = true
	connections := make([]net.Conn, 0, len(s.connections))
	for conn, cancel := range s.connections {
		cancel()
		connections = append(connections, *conn)
	}
	if len(connections) > 0 && s.drained == nil {
		s.drained = make(chan struct{})
	}
	drained := s.drained
	s.connectionMu.Unlock()
	for _, conn := range connections {
		conn.Close()
	}

	if drained != nil {
		timer := time.NewTimer(2 * time.Second)
		defer timer.Stop()
		select {
		case <-drained:
		case <-timer.C:
			return errors.New("等待转发连接停止超时")
		}
	}
	return nil
}

func (s *defaultService) Status() *Status {
	return s.status
}

func (s *defaultService) Close() error {
	return errors.Join(s.closeResources(), s.checkpointTraffic())
}

func (s *defaultService) closeResources() error {
	s.closeOnce.Do(func() {
		s.execCmds("pre-down", s.options.preDown)
		defer s.execCmds("post-down", s.options.postDown)

		if closer, ok := s.handler.(io.Closer); ok {
			closer.Close()
		}
		if err := s.listener.Close(); !errors.Is(err, net.ErrClosed) {
			s.listenerCloseErr = err
		}
	})
	return s.listenerCloseErr
}

func (s *defaultService) execCmds(phase string, cmds []string) {
	for _, cmd := range cmds {
		cmd := strings.TrimSpace(cmd)
		if cmd == "" {
			continue
		}
		s.options.logger.Info(cmd)

		if err := exec.Command("/bin/sh", "-c", cmd).Run(); err != nil {
			s.options.logger.Warnf("[%s] %s: %v", phase, cmd, err)
		}
	}
}

func (s *defaultService) setState(state State) {
	s.status.setState(state)

	msg := fmt.Sprintf("service %s is %s", s.name, state)
	s.status.addEvent(Event{
		Time:    time.Now(),
		Message: msg,
	})

	if obs := s.options.observer; obs != nil {
		obs.Observe(context.Background(), []observer.Event{ServiceEvent{
			Kind:    "service",
			Service: s.name,
			State:   state,
			Msg:     msg,
		}})
	}
}

func (s *defaultService) checkpointTraffic() error {
	st := s.status.Stats()
	if st == nil || s.options.observer == nil || trafficReports == nil {
		return nil
	}
	s.trafficMu.Lock()
	defer s.trafficMu.Unlock()

	counters, canAcknowledge := st.(*xstats.Stats)
	var snapshot xstats.TrafficSnapshot
	var in, out, nextIn, nextOut uint64
	if canAcknowledge {
		snapshot = counters.SnapshotTraffic()
		in, out = snapshot.Input, snapshot.Output
	} else {
		nextIn, nextOut = st.Get(stats.KindInputBytes), st.Get(stats.KindOutputBytes)
		in, out = nextIn, nextOut
		// Other Stats implementations expose cumulative counters without an acknowledgement method.
		if in >= s.lastTrafficIn {
			in -= s.lastTrafficIn
		}
		if out >= s.lastTrafficOut {
			out -= s.lastTrafficOut
		}
	}
	sampledAt := time.Now().UnixMilli()
	if in == 0 && out == 0 {
		s.trafficSampleStart = sampledAt
		return nil
	}
	if s.trafficStream == "" {
		s.trafficStream = xid.New().String()
	}
	report := TrafficReportItem{N: s.name, U: int64(out), D: int64(in), StreamID: s.trafficStream,
		Sequence: s.trafficSequence + 1, SampledAtMs: sampledAt, SampleStartMs: s.trafficSampleStart}
	report.setTrafficSamples(snapshot.Samples)
	if err := trafficReports.save(report); err != nil {
		if s.options.logger != nil && !s.trafficCheckpointFailed {
			s.options.logger.Warnf("无法保存待上报流量，保留在服务计数器中: %v", err)
		}
		s.trafficCheckpointFailed = true
		return err
	}
	s.trafficCheckpointFailed = false
	s.trafficSequence++
	s.trafficSampleStart = sampledAt
	if canAcknowledge {
		counters.AcknowledgeSnapshot(snapshot)
	} else {
		s.lastTrafficIn, s.lastTrafficOut = nextIn, nextOut
	}
	return nil
}

func (s *defaultService) observeStats(ctx context.Context) {
	if s.options.observer == nil {
		return
	}

	d := s.options.observerPeriod
	if d == 0 {
		d = 5 * time.Second
	}
	if d < time.Second {
		d = 1 * time.Second
	}

	var events []observer.Event
	defer func() { _ = s.checkpointTraffic() }()

	ticker := time.NewTicker(d)
	defer ticker.Stop()

	for {
		select {
		case <-ticker.C:
			_ = s.checkpointTraffic()
			st := s.status.Stats()

			// First, try to send any pending events
			if len(events) > 0 {
				if err := s.options.observer.Observe(ctx, events); err == nil {
					events = nil
				}
				continue
			}

			if st == nil {
				continue
			}

			isUpdated := st.IsUpdated()
			if isUpdated {
				inputBytes := st.Get(stats.KindInputBytes)
				outputBytes := st.Get(stats.KindOutputBytes)
				if counters, ok := st.(*xstats.Stats); ok {
					inputBytes, outputBytes = counters.ObserverTraffic()
				}

				evs := []observer.Event{
					xstats.StatsEvent{
						Kind:         "service",
						Service:      s.name,
						TotalConns:   st.Get(stats.KindTotalConns),
						CurrentConns: st.Get(stats.KindCurrentConns),
						InputBytes:   inputBytes,
						OutputBytes:  outputBytes,
						TotalErrs:    st.Get(stats.KindTotalErrs),
					},
				}
				if err := s.options.observer.Observe(ctx, evs); err != nil {
					fmt.Printf("发送观察器事件失败: %v", err)
					events = evs
				}
			}

		case <-ctx.Done():
			return
		}
	}
}

type ServiceEvent struct {
	Kind    string
	Service string
	State   State
	Msg     string
}

func (ServiceEvent) Type() observer.EventType {
	return observer.EventStatus
}

func wrapConnPDetection(conn net.Conn, relay bool) net.Conn {
	return &detectConn{
		Conn:   conn,
		reader: bufio.NewReader(conn),
		relay:  relay,
	}
}

type detectConn struct {
	net.Conn
	reader   *bufio.Reader
	detected bool
	relay    bool
	ss       protodetect.Observer
}

func (c *detectConn) Read(b []byte) (int, error) {
	n, err := c.reader.Read(b)
	if n > 0 && !c.detected {
		c.detected = true
		if detectProtocol(b[:n], c.Conn) {
			return 0, fmt.Errorf("connection blocked")
		}
	}
	// 隧道的 relay 报文不按全加密判断；用户流量已经在隧道入口的转发服务上检查过了
	if n > 0 && blockedProtocols.Load()&blockSS != 0 && !c.relay && !isUDPConn(c.Conn) && c.ss.Feed(b[:n]) {
		c.Conn.Close()
		return 0, fmt.Errorf("connection blocked")
	}
	return n, err
}

func isUDPConn(conn net.Conn) bool {
	network := conn.RemoteAddr().Network()
	return network == "udp" || network == "udp4" || network == "udp6"
}

func detectProtocol(data []byte, conn net.Conn) (blocked bool) {
	// 如果是 UDP，则不检测，直接放行
	if isUDPConn(conn) {
		return false
	}

	flags := blockedProtocols.Load()
	if flags&blockHTTP != 0 && detectHTTP(data) {
		conn.Close()
		return true
	}

	if flags&blockTLS != 0 && detectTLS(data) {
		conn.Close()
		return true
	}

	if flags&blockSOCKS != 0 && detectSOCKS(data) {
		conn.Close()
		return true
	}

	return false
}

func detectHTTP(data []byte) bool {
	if len(data) < 3 {
		return false
	}
	switch {
	case len(data) >= 3 && data[0] == 'G' && data[1] == 'E' && data[2] == 'T':
		return true
	case len(data) >= 4 && data[0] == 'P' && data[1] == 'O' && data[2] == 'S' && data[3] == 'T':
		return true
	case len(data) >= 3 && data[0] == 'P' && data[1] == 'U' && data[2] == 'T':
		return true
	case len(data) >= 6 && data[0] == 'D' && data[1] == 'E' && data[2] == 'L' &&
		data[3] == 'E' && data[4] == 'T' && data[5] == 'E':
		return true
	case len(data) >= 4 && data[0] == 'H' && data[1] == 'E' && data[2] == 'A' && data[3] == 'D':
		return true
	case len(data) >= 7 && data[0] == 'O' && data[1] == 'P' && data[2] == 'T' &&
		data[3] == 'I' && data[4] == 'O' && data[5] == 'N' && data[6] == 'S':
		return true
	case len(data) >= 5 && data[0] == 'P' && data[1] == 'A' && data[2] == 'T' &&
		data[3] == 'C' && data[4] == 'H':
		return true
	case len(data) >= 7 && data[0] == 'C' && data[1] == 'O' && data[2] == 'N' &&
		data[3] == 'N' && data[4] == 'E' && data[5] == 'C' && data[6] == 'T': // HTTPS proxy
		return true
	default:
		return false
	}
}

func detectTLS(data []byte) bool {
	if len(data) < 5 {
		return false
	}
	if data[0] == 0x16 && data[1] == 0x03 && data[2] >= 0x01 && data[2] <= 0x04 {
		return true
	}
	return false
}

func detectSOCKS(data []byte) bool {
	if len(data) == 0 {
		return false
	}

	switch data[0] {
	case 0x04:
		if len(data) < 7 {
			return false
		}
		cmd := data[1]
		if cmd != 0x01 && cmd != 0x02 {
			return false
		}
		return true
	case 0x05:
		if len(data) < 2 {
			return false
		}
		nMethods := int(data[1])
		if len(data) < 2+nMethods {
			return false
		}
		for _, method := range data[2 : 2+nMethods] {
			if method == 0x00 || method == 0x02 {
				return true
			}
		}
	}
	return false
}

// Config 配置结构体
type Config struct {
	Addr   string `json:"addr"`
	Secret string `json:"secret"`
	Http   int    `json:"http"`
	Tls    int    `json:"tls"`
	Socks  int    `json:"socks"`
	Ss     int    `json:"ss"`
}

func LoadConfig(configPath string) (string, error) {
	if _, err := os.Stat(configPath); os.IsNotExist(err) {
		return "", fmt.Errorf("配置文件不存在: %s", configPath)
	}

	data, err := os.ReadFile(configPath)
	if err != nil {
		return "", fmt.Errorf("读取配置文件失败: %v", err)
	}

	var config Config
	if err := json.Unmarshal(data, &config); err != nil {
		return "", fmt.Errorf("解析配置文件失败: %v", err)
	}

	SetProtocolBlock(config.Http, config.Tls, config.Socks, config.Ss)

	return "", nil

}
