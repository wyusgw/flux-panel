package udp

import (
	"net"
	"strings"
	"testing"
	"time"

	"github.com/go-gost/core/logger"
	udpnet "github.com/wyusgw/flux-panel/fluxnode/x/internal/net/udp"
)

func freeUDPPort(t *testing.T) int {
	t.Helper()
	c, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4zero, Port: 0})
	if err != nil {
		t.Skip("cannot allocate udp port:", err)
	}
	defer c.Close()
	return c.LocalAddr().(*net.UDPAddr).Port
}

// 沙箱或防火墙可能挡住发往本机非回环地址的 UDP，先用普通套接字做对照，对照都不通的地址不参与断言
func plainReachable(ip net.IP) bool {
	srv, err := net.ListenUDP("udp4", &net.UDPAddr{IP: ip, Port: 0})
	if err != nil {
		return false
	}
	defer srv.Close()
	srv.SetDeadline(time.Now().Add(time.Second))
	cli, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4zero, Port: 0})
	if err != nil {
		return false
	}
	defer cli.Close()
	if _, err := cli.WriteTo([]byte("x"), srv.LocalAddr()); err != nil {
		return false
	}
	_, _, err = srv.ReadFromUDP(make([]byte, 4))
	return err == nil
}

// 向本机每个 IPv4 地址发包，回包的源地址必须等于被访问的那个地址
func TestSourceInOutRepliesFromSameIP(t *testing.T) {
	port := freeUDPPort(t)
	mc, err := listenSourceInOut(port, true)
	if err != nil {
		t.Fatal(err)
	}
	defer mc.Close()

	go func() {
		buf := make([]byte, 1500)
		for {
			n, addr, err := mc.ReadFrom(buf)
			if err != nil {
				return
			}
			mc.WriteTo(buf[:n], addr)
		}
	}()

	tested := 0
	for _, c := range mc.conns {
		dst := c.LocalAddr().(*net.UDPAddr)
		if dst.IP.To4() == nil {
			continue
		}
		if !dst.IP.IsLoopback() && !plainReachable(dst.IP) {
			t.Logf("skip %s: not reachable even with plain sockets", dst.IP)
			continue
		}
		cli, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4zero, Port: 0})
		if err != nil {
			t.Fatal(err)
		}
		cli.SetDeadline(time.Now().Add(2 * time.Second))
		if _, err := cli.WriteTo([]byte("ping"), dst); err != nil {
			cli.Close()
			t.Fatal(err)
		}
		buf := make([]byte, 16)
		n, from, err := cli.ReadFromUDP(buf)
		cli.Close()
		if err != nil {
			t.Fatalf("no reply via %s: %v", dst.IP, err)
		}
		if string(buf[:n]) != "ping" {
			t.Fatalf("unexpected reply %q", buf[:n])
		}
		if !from.IP.Equal(dst.IP) {
			t.Fatalf("reply came from %s, want %s", from.IP, dst.IP)
		}
		tested++
	}
	t.Logf("verified replies from %d IPv4 addresses", tested)
	if tested == 0 {
		t.Skip("no ipv4 socket tested")
	}
}

func TestSourceInOutListensOnBothLoopbackFamilies(t *testing.T) {
	control, err := net.ListenUDP("udp6", &net.UDPAddr{IP: net.IPv6loopback})
	if err != nil {
		t.Skip("IPv6 loopback unavailable:", err)
	}
	control.Close()

	port := freeUDPPort(t)
	mc, err := listenSourceInOut(port, false)
	if err != nil {
		t.Fatal(err)
	}
	defer mc.Close()
	for _, ip := range []net.IP{net.IPv4(127, 0, 0, 1), net.IPv6loopback} {
		t.Run(ip.String(), func(t *testing.T) {
			client, err := net.DialUDP("udp", nil, &net.UDPAddr{IP: ip, Port: port})
			if err != nil {
				t.Fatal(err)
			}
			defer client.Close()
			deadline := time.Now().Add(time.Second)
			client.SetDeadline(deadline)
			mc.SetDeadline(deadline)
			if _, err := client.Write([]byte("ping")); err != nil {
				t.Fatal(err)
			}
			buf := make([]byte, 16)
			n, peer, err := mc.ReadFrom(buf)
			if err != nil {
				t.Fatal(err)
			}
			if _, err := mc.WriteTo(buf[:n], peer); err != nil {
				t.Fatal(err)
			}
			n, from, err := client.ReadFromUDP(buf)
			if err != nil || string(buf[:n]) != "ping" || !from.IP.Equal(ip) {
				t.Fatalf("read %q from %v: %v", buf[:n], from, err)
			}
		})
	}
}

func TestSourceInOutRejectsAnIncompleteBind(t *testing.T) {
	occupied, err := net.ListenUDP("udp6", &net.UDPAddr{IP: net.IPv6loopback})
	if err != nil {
		t.Skip("IPv6 loopback unavailable:", err)
	}
	defer occupied.Close()
	port := occupied.LocalAddr().(*net.UDPAddr).Port
	multi, err := listenSourceInOut(port, false)
	if multi != nil || err == nil || !strings.Contains(err.Error(), "::1") {
		t.Fatalf("expected an IPv6 bind error, got listener %v and error %v", multi, err)
	}
	// Roll back any IPv4 sockets that were opened before the failure.
	ipv4, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: port})
	if err != nil {
		t.Fatal(err)
	}
	ipv4.Close()
}

func TestSourceInOutKeepsSeparateSessionsForSameClient(t *testing.T) {
	listen := func() *net.UDPConn {
		t.Helper()
		c, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { c.Close() })
		return c
	}
	client, first, second := listen(), listen(), listen()
	mc := newMultiPacketConn([]*net.UDPConn{first, second}, 0)
	if err := client.SetReadDeadline(time.Now().Add(3 * time.Second)); err != nil {
		t.Fatal(err)
	}
	ln := udpnet.NewListener(mc, &udpnet.ListenConfig{
		Backlog: 2, ReadQueueSize: 2, ReadBufferSize: 1500, Keepalive: true, TTL: time.Minute,
		Logger: logger.Default(),
	})
	t.Cleanup(func() { ln.Close() })
	sessions := make(chan net.Conn, 2)
	go func() {
		for i := 0; i < cap(sessions); i++ {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			sessions <- c
		}
	}()
	writeAndAccept := func(dst net.Addr) net.Conn {
		t.Helper()
		if _, err := client.WriteTo([]byte("ping"), dst); err != nil {
			t.Fatal(err)
		}
		select {
		case conn := <-sessions:
			return conn
		case <-time.After(time.Second):
			t.Fatalf("no separate session for %s", dst)
			return nil
		}
	}

	firstSession := writeAndAccept(first.LocalAddr())
	secondSession := writeAndAccept(second.LocalAddr())
	for _, reply := range []struct {
		conn net.Conn
		from net.Addr
	}{
		{firstSession, first.LocalAddr()},
		{secondSession, second.LocalAddr()},
	} {
		if _, ok := reply.conn.RemoteAddr().(*net.UDPAddr); !ok {
			t.Fatalf("unexpected remote address type %T", reply.conn.RemoteAddr())
		}
		if reply.conn.LocalAddr().String() != reply.from.String() {
			t.Fatalf("session local address is %s, want %s", reply.conn.LocalAddr(), reply.from)
		}
		if _, err := reply.conn.Write([]byte("pong")); err != nil {
			t.Fatal(err)
		}
		buf := make([]byte, 16)
		n, from, err := client.ReadFromUDP(buf)
		if err != nil {
			t.Fatal(err)
		}
		if from.String() != reply.from.String() || string(buf[:n]) != "pong" {
			t.Fatalf("got %q from %s, want pong from %s", buf[:n], from, reply.from)
		}
	}
}

func TestWriteToUnknownPeerFails(t *testing.T) {
	port := freeUDPPort(t)
	mc, err := listenSourceInOut(port, true)
	if err != nil {
		t.Fatal(err)
	}
	defer mc.Close()
	if _, err := mc.WriteTo([]byte("x"), &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 9}); err == nil {
		t.Fatal("expected error for unknown peer")
	}
	mc.Close()
	if _, _, err := mc.ReadFrom(make([]byte, 8)); err == nil {
		t.Fatal("expected error after close")
	}
}
