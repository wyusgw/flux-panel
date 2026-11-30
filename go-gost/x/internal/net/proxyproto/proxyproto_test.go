package proxyproto

import (
	"bufio"
	"bytes"
	"io"
	"net"
	"strconv"
	"testing"
	"time"

	proxyproto "github.com/pires/go-proxyproto"
)

type queuedListener struct {
	net.Listener
	connections []net.Conn
}

func (l *queuedListener) Accept() (net.Conn, error) {
	if len(l.connections) == 0 {
		return nil, net.ErrClosed
	}
	conn := l.connections[0]
	l.connections = l.connections[1:]
	return conn, nil
}

func TestRequireHeaderRejectsInvalidConnectionsAndKeepsPayload(t *testing.T) {
	for _, version := range []byte{1, 2} {
		t.Run(strconv.Itoa(int(version)), func(t *testing.T) {
			src := &net.TCPAddr{IP: net.IPv4(192, 0, 2, 1), Port: 1234}
			dst := &net.TCPAddr{IP: net.IPv4(192, 0, 2, 2), Port: 4321}
			header, err := proxyproto.HeaderProxyFromAddrs(version, src, dst).Format()
			if err != nil {
				t.Fatal(err)
			}
			payload := []byte("application data")
			data := [][]byte{
				[]byte("plain connection"),
				[]byte("PROXY TCP4 invalid 192.0.2.2 1234 4321\r\n"),
				append(header, payload...),
			}
			var clients []net.Conn
			listener := &queuedListener{}
			for _, message := range data {
				client, server := net.Pipe()
				defer client.Close()
				defer server.Close()
				client.SetDeadline(time.Now().Add(3 * time.Second))
				go client.Write(message)
				clients = append(clients, client)
				listener.connections = append(listener.connections, server)
			}
			conn, err := RequireHeader(listener, time.Second).Accept()
			if err != nil {
				t.Fatal(err)
			}
			defer conn.Close()
			if got := conn.RemoteAddr().String(); got != src.String() {
				t.Fatalf("remote address = %s, want %s", got, src)
			}
			got := make([]byte, len(payload))
			if _, err := io.ReadFull(conn, got); err != nil || !bytes.Equal(got, payload) {
				t.Fatalf("read application data %q: %v", got, err)
			}
			for _, client := range clients[:2] {
				if _, err := client.Read(make([]byte, 1)); err != io.EOF {
					t.Fatalf("invalid connection was not closed: %v", err)
				}
			}
		})
	}
}

type recordedConn struct {
	net.Conn
	writes [][]byte
}

func (c *recordedConn) Write(p []byte) (int, error) {
	c.writes = append(c.writes, bytes.Clone(p))
	return len(p), nil
}

func TestWrapClientConnPrependsHeaderToEveryDatagram(t *testing.T) {
	for _, addresses := range [][2]string{
		{"192.0.2.1", "192.0.2.2"},
		{"2001:db8::1", "2001:db8::2"},
	} {
		t.Run(addresses[0], func(t *testing.T) {
			src := &net.UDPAddr{IP: net.ParseIP(addresses[0]), Port: 1234}
			dst := &net.UDPAddr{IP: net.ParseIP(addresses[1]), Port: 4321}
			wire := &recordedConn{}
			conn, err := WrapClientConn(2, src, dst, wire)
			if err != nil {
				t.Fatal(err)
			}
			payloads := []string{"first datagram", "second datagram"}
			for _, payload := range payloads {
				if n, err := conn.Write([]byte(payload)); n != len(payload) || err != nil {
					t.Fatalf("write application data: %d, %v", n, err)
				}
			}
			if len(wire.writes) != len(payloads) {
				t.Fatalf("got %d writes, want %d", len(wire.writes), len(payloads))
			}
			for i, packet := range wire.writes {
				reader := bufio.NewReader(bytes.NewReader(packet))
				header, err := proxyproto.Read(reader)
				if err != nil {
					t.Fatalf("packet %d PROXY header: %v", i, err)
				}
				if !header.TransportProtocol.IsDatagram() || header.SourceAddr.String() != src.String() || header.DestinationAddr.String() != dst.String() {
					t.Fatalf("packet %d incorrect PROXY data: %+v", i, header)
				}
				payload, err := io.ReadAll(reader)
				if err != nil || string(payload) != payloads[i] {
					t.Fatalf("packet %d application data %q: %v", i, payload, err)
				}
			}
		})
	}
}
