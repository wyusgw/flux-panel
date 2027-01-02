package wrapper

import (
	"net"

	limiter "github.com/go-gost/core/limiter/conn"
)

type listener struct {
	net.Listener
	limiter limiter.ConnLimiter
}

func WrapListener(limiter limiter.ConnLimiter, ln net.Listener) net.Listener {
	if limiter == nil {
		return ln
	}

	return &listener{
		limiter:  limiter,
		Listener: ln,
	}
}

func (ln *listener) Accept() (net.Conn, error) {
	for {
		c, err := ln.Listener.Accept()
		if err != nil {
			return nil, err
		}

		host, _, _ := net.SplitHostPort(c.RemoteAddr().String())
		lim := ln.limiter.Limiter(host)
		if lim != nil && !lim.Allow(1) {
			// 已关闭的 UDP 会话仍可能有排队的数据包，不能交给转发处理器。
			c.Close()
			continue
		}
		return WrapConn(lim, c), nil
	}
}
