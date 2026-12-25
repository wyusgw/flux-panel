package main

import (
	"context"
	"flag"
	"fmt"
	"log"
	_ "net/http/pprof"
	"os"
	"os/exec"
	"runtime"
	"strings"
	"sync"

	"github.com/go-gost/core/logger"
	xlogger "github.com/wyusgw/flux-panel/fluxnode/x/logger"
	"github.com/wyusgw/flux-panel/fluxnode/x/service"
	"github.com/wyusgw/flux-panel/fluxnode/x/socket"
	"github.com/judwhite/go-svc"
)

type stringList []string

func (l *stringList) String() string {
	return fmt.Sprintf("%s", *l)
}
func (l *stringList) Set(value string) error {
	*l = append(*l, value)
	return nil
}

var (
	cfgFile      string
	outputFormat string
	services     stringList
	nodes        stringList
	debug        bool
	trace        bool
	apiAddr      string
	metricsAddr  string
)

func init() {
	log.SetFlags(log.LstdFlags | log.Lshortfile | log.Lmicroseconds)

	args := strings.Join(os.Args[1:], "  ")

	if strings.Contains(args, " -- ") {
		var (
			wg  sync.WaitGroup
			ret int
		)

		ctx, cancel := context.WithCancel(context.Background())
		defer cancel()

		for wid, wargs := range strings.Split(" "+args+" ", " -- ") {
			wg.Add(1)
			go func(wid int, wargs string) {
				defer wg.Done()
				defer cancel()
				worker(wid, strings.Split(wargs, "  "), &ctx, &ret)
			}(wid, strings.TrimSpace(wargs))
		}

		wg.Wait()

		os.Exit(ret)
	}
}

func worker(id int, args []string, ctx *context.Context, ret *int) {
	cmd := exec.CommandContext(*ctx, os.Args[0], args...)

	cmd.Stdout = os.Stdout
	cmd.Stderr = os.Stderr
	cmd.Env = append(os.Environ(), fmt.Sprintf("_FLUXNODE_ID=%d", id))

	if err := cmd.Run(); err != nil {
		log.Fatal(err)
	}
	if cmd.ProcessState.Exited() {
		*ret = cmd.ProcessState.ExitCode()
	}
}

func main() {
	var printVersion, printNodeVersion bool

	flag.Var(&services, "L", "service list")
	flag.Var(&nodes, "F", "chain node list")
	flag.StringVar(&cfgFile, "C", "", "configuration file")
	flag.BoolVar(&printVersion, "V", false, "print version")
	flag.BoolVar(&printNodeVersion, "node-version", false, "print the node version reported to the panel")
	flag.StringVar(&outputFormat, "O", "", "output format, one of yaml|json format")
	flag.BoolVar(&debug, "D", false, "debug mode")
	flag.BoolVar(&trace, "DD", false, "trace mode")
	flag.StringVar(&apiAddr, "api", "", "api service address")
	flag.StringVar(&metricsAddr, "metrics", "", "metrics service address")
	flag.Parse()

	if printNodeVersion {
		fmt.Println(versionWithBuildTimestamp(nodeVersion))
		return
	}

	if printVersion {
		fmt.Fprintf(os.Stdout, "fluxnode %s (%s %s/%s)\n",
			versionWithBuildTimestamp(version), runtime.Version(), runtime.GOOS, runtime.GOARCH)
		os.Exit(0)
	}

	// 加载配置文件
	config, err := LoadConfig("config.json")
	if err != nil {
		fmt.Printf("配置加载失败: %v\n", err)
		fmt.Println("请确保当前目录存在 config.json 文件")
		os.Exit(1)
	}

	service.SetProtocolBlock(config.Http, config.Tls, config.Socks, config.Ss)
	fmt.Printf("配置加载成功 - addr: %s\n", config.Addr)

	log := xlogger.NewLogger()
	logger.SetDefault(log)

	origin, err := panelOrigin(config.Addr)
	if err != nil {
		log.Fatal(err)
		return
	}
	service.SetHTTPReportURL(origin.String(), config.Secret)
	if err := service.SetReportProxy(config.Proxy); err != nil {
		fmt.Printf("代理配置无效，上报将直连面板: %v\n", err)
	}
	if err := service.StartTrafficOutbox(".traffic-outbox"); err != nil {
		logger.Default().Fatalf("无法初始化流量补送目录: %v", err)
	}
	spoolContext, stopSpool := context.WithCancel(context.Background())
	defer stopSpool()
	go service.RestoreTrafficSpoolAliases(spoolContext)
	wsReporter := socket.StartWebSocketReporterWithConfig(origin.String(), config.Secret, config.Http, config.Tls, config.Socks, config.Ss, versionWithBuildTimestamp(nodeVersion))
	defer wsReporter.Stop()

	p := &program{}
	if err := svc.Run(p); err != nil {
		logger.Default().Fatal(err)
	}
}

// GOOS=linux GOARCH=amd64 go build -ldflags="-s -w -X main.buildTimestamp=$(date -u +%Y%m%dT%H%M%SZ)" -o fluxnode
// upx --best --lzma fluxnode
