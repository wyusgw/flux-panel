package wrapper

import (
	"net"
	"testing"

	"github.com/wyusgw/flux-panel/fluxnode/x/limiter/conn"
	"github.com/wyusgw/flux-panel/fluxnode/x/logger"
)

type queuedListener struct {
	net.Listener
	pending []net.Conn
}

func (l *queuedListener) Accept() (net.Conn, error) {
	if len(l.pending) == 0 {
		return nil, net.ErrClosed
	}
	c := l.pending[0]
	l.pending = l.pending[1:]
	return c, nil
}

type testPeer struct {
	net.Conn
	addr   net.Addr
	closed bool
}

func (p *testPeer) RemoteAddr() net.Addr { return p.addr }
func (p *testPeer) Close() error         { p.closed = true; return nil }

func TestAcceptSkipsRejectedConnections(t *testing.T) {
	limits := conn.NewConnLimiter(conn.LoggerOption(logger.Nop()), conn.LimitsOption("$ 2", "$$ 1"))
	first := &testPeer{addr: &net.TCPAddr{IP: net.IPv4(192, 0, 2, 1), Port: 1000}}
	sameIP := &testPeer{addr: &net.UDPAddr{IP: net.IPv4(192, 0, 2, 1), Port: 1001}}
	second := &testPeer{addr: &net.UDPAddr{IP: net.IPv4(192, 0, 2, 2), Port: 1002}}
	overTotal := &testPeer{addr: &net.TCPAddr{IP: net.IPv4(192, 0, 2, 3), Port: 1003}}
	tcp := &queuedListener{pending: []net.Conn{first, overTotal}}
	udp := &queuedListener{pending: []net.Conn{sameIP, second}}
	tcpIn, udpIn := WrapListener(limits, tcp), WrapListener(limits, udp)
	c1, err := tcpIn.Accept()
	if err != nil {
		t.Fatal(err)
	}
	c2, err := udpIn.Accept()
	if err != nil || !sameIP.closed || c2.RemoteAddr() != second.addr {
		t.Fatalf("expected the second IP after dropping the first IP's UDP session, got %v, %v", c2, err)
	}
	defer c2.Close()
	if c, err := tcpIn.Accept(); c != nil || err != net.ErrClosed || !overTotal.closed {
		t.Fatalf("over-limit TCP connection reached the handler: %v, %v", c, err)
	}
	c1.Close()
	next := &testPeer{addr: first.addr}
	tcp.pending = []net.Conn{next}
	c3, err := tcpIn.Accept()
	if err != nil || next.closed {
		t.Fatalf("closing a connection did not release both limits: %v", err)
	}
	c3.Close()
}
