package udp

import (
	"errors"
	"fmt"
	"net"
	"sync"
	"time"
)

// 源进源出：对监听通配地址的 UDP 服务，改为在每个网卡的 IP 上各监听一个套接字，
// 每个会话保留接收报文的套接字，回包从同一个源 IP 发出。

const sourceReadChanLen = 256

type multiPacket struct {
	data []byte
	addr *sourceAddr
}

type sourceAddr struct {
	*net.UDPAddr
	socket *net.UDPConn
}

func (a *sourceAddr) LocalAddr() net.Addr  { return a.socket.LocalAddr() }
func (a *sourceAddr) RemoteAddr() net.Addr { return a.UDPAddr }

type multiPacketConn struct {
	conns []*net.UDPConn
	ch    chan multiPacket

	closeOnce sync.Once
	closed    chan struct{}
}

func newMultiPacketConn(conns []*net.UDPConn, bufSize int) *multiPacketConn {
	m := &multiPacketConn{
		conns:  conns,
		ch:     make(chan multiPacket, sourceReadChanLen),
		closed: make(chan struct{}),
	}
	if bufSize <= 0 {
		bufSize = 65535
	}
	for _, c := range conns {
		go m.readLoop(c, bufSize)
	}
	return m
}

func (m *multiPacketConn) readLoop(c *net.UDPConn, bufSize int) {
	buf := make([]byte, bufSize)
	for {
		n, addr, err := c.ReadFromUDP(buf)
		if err != nil {
			select {
			case <-m.closed:
				return
			default:
			}
			var ne net.Error
			if errors.As(err, &ne) && ne.Timeout() {
				continue
			}
			// 单个套接字出错（例如网卡地址被移除）不影响其他套接字
			return
		}
		data := make([]byte, n)
		copy(data, buf[:n])
		select {
		case m.ch <- multiPacket{data: data, addr: &sourceAddr{UDPAddr: addr, socket: c}}:
		case <-m.closed:
			return
		}
	}
}

func (m *multiPacketConn) ReadFrom(b []byte) (int, net.Addr, error) {
	select {
	case p := <-m.ch:
		n := copy(b, p.data)
		return n, p.addr, nil
	case <-m.closed:
		return 0, nil, net.ErrClosed
	}
}

func (m *multiPacketConn) WriteTo(b []byte, addr net.Addr) (int, error) {
	peer, ok := addr.(*sourceAddr)
	if !ok || peer == nil {
		return 0, errors.New("udp: no source socket for peer")
	}
	return peer.socket.WriteToUDP(b, peer.UDPAddr)
}

func (m *multiPacketConn) Close() error {
	var err error
	m.closeOnce.Do(func() {
		close(m.closed)
		for _, c := range m.conns {
			if e := c.Close(); e != nil && err == nil {
				err = e
			}
		}
	})
	return err
}

func (m *multiPacketConn) LocalAddr() net.Addr {
	a := m.conns[0].LocalAddr().(*net.UDPAddr)
	for _, conn := range m.conns {
		if conn.LocalAddr().(*net.UDPAddr).IP.To4() == nil {
			return &net.UDPAddr{IP: net.IPv6zero, Port: a.Port}
		}
	}
	return &net.UDPAddr{IP: net.IPv4zero, Port: a.Port}
}

func (m *multiPacketConn) SetDeadline(t time.Time) error {
	return m.each(func(c *net.UDPConn) error { return c.SetDeadline(t) })
}

func (m *multiPacketConn) SetReadDeadline(t time.Time) error {
	return m.each(func(c *net.UDPConn) error { return c.SetReadDeadline(t) })
}

func (m *multiPacketConn) SetWriteDeadline(t time.Time) error {
	return m.each(func(c *net.UDPConn) error { return c.SetWriteDeadline(t) })
}

func (m *multiPacketConn) each(f func(*net.UDPConn) error) error {
	var first error
	for _, c := range m.conns {
		if err := f(c); err != nil && first == nil {
			first = err
		}
	}
	return first
}

// listenSourceInOut 在 port 上为每个网卡的可用单播 IP 各监听一个 UDP 套接字。
// ipv4Only 为 true 时只监听 IPv4 地址。
func listenSourceInOut(port int, ipv4Only bool) (*multiPacketConn, error) {
	addrs, err := net.InterfaceAddrs()
	if err != nil {
		return nil, fmt.Errorf("list UDP source addresses: %w", err)
	}
	var conns []*net.UDPConn
	seen := map[string]bool{}
	for _, a := range addrs {
		ipNet, ok := a.(*net.IPNet)
		if !ok {
			continue
		}
		ip := ipNet.IP
		if ip.IsUnspecified() || ip.IsMulticast() || ip.IsLinkLocalUnicast() {
			continue
		}
		is4 := ip.To4() != nil
		if ipv4Only && !is4 {
			continue
		}
		network := "udp6"
		if is4 {
			network = "udp4"
		}
		key := ip.String()
		if seen[key] {
			continue
		}
		seen[key] = true
		c, err := net.ListenUDP(network, &net.UDPAddr{IP: ip, Port: port})
		if err != nil {
			for _, bound := range conns {
				bound.Close()
			}
			return nil, fmt.Errorf("bind UDP source address %s: %w", ip, err)
		}
		conns = append(conns, c)
	}
	if len(conns) == 0 {
		return nil, errors.New("no local UDP source addresses available")
	}
	return newMultiPacketConn(conns, 0), nil
}
