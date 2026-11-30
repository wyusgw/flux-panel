package proxyproto

import (
	"io"
	"net"

	"github.com/go-gost/core/common/bufpool"
	proxyproto "github.com/pires/go-proxyproto"
)

func WrapClientConn(ppv int, src, dst net.Addr, c net.Conn) (net.Conn, error) {
	if ppv <= 0 {
		return c, nil
	}

	header := proxyproto.HeaderProxyFromAddrs(byte(ppv), src, dst)
	if header.TransportProtocol.IsDatagram() {
		b, err := header.Format()
		if err != nil {
			return nil, err
		}
		return &datagramConn{Conn: c, header: b}, nil
	}
	if _, err := header.WriteTo(c); err != nil {
		return nil, err
	}
	return c, nil
}

type datagramConn struct {
	net.Conn
	header []byte
}

func (c *datagramConn) Write(payload []byte) (int, error) {
	packet := bufpool.Get(len(c.header) + len(payload))
	defer bufpool.Put(packet)
	copy(packet, c.header)
	copy(packet[len(c.header):], payload)
	n, err := c.Conn.Write(packet)
	if err == nil && n < len(packet) {
		err = io.ErrShortWrite
	}
	return max(0, n-len(c.header)), err
}
