//go:build windows

package main

import (
	"context"
	"fmt"
	"net"
	"net/netip"
	"sync"
	"time"

	box "github.com/sagernet/sing-box"

	"github.com/sagernet/sing-box/adapter/certificate"
	"github.com/sagernet/sing-box/adapter/endpoint"
	"github.com/sagernet/sing-box/adapter/inbound"
	"github.com/sagernet/sing-box/adapter/outbound"
	"github.com/sagernet/sing-box/adapter/service"
	"github.com/sagernet/sing-box/dns"
	"github.com/sagernet/sing-box/dns/transport"
	"github.com/sagernet/sing-box/dns/transport/local"
	"github.com/sagernet/sing-box/option"
	"github.com/sagernet/sing-box/protocol/direct"
	"github.com/sagernet/sing-box/protocol/openvpn"
	"github.com/sagernet/sing-box/protocol/shadowsocks"
	"github.com/sagernet/sing-box/protocol/ssh"
	"github.com/sagernet/sing-box/protocol/trojan"
	tunProtocol "github.com/sagernet/sing-box/protocol/tun"
	"github.com/sagernet/sing-box/protocol/vless"
	"github.com/sagernet/sing-box/protocol/vmess"
	sbjson "github.com/sagernet/sing/common/json"
	"golang.org/x/sys/windows"
)

type windowsTunnel struct {
	mu       sync.Mutex
	current  *windowsTunnelSession
	phase    string
	message  string
	elevated bool
}

type windowsTunnelSession struct {
	adapter string
	cancel  context.CancelFunc
	done    chan struct{}
}

// Register only the interfaces emitted by our managed configuration. There is
// no web control server, script, alternative inbound, or full config importer.
func managedCoreContext(ctx context.Context) context.Context {
	in := inbound.NewRegistry()
	tunProtocol.RegisterInbound(in)
	out := outbound.NewRegistry()
	direct.RegisterOutbound(out) // Required internal fallback factory, not a selected route.
	shadowsocks.RegisterOutbound(out)
	ssh.RegisterOutbound(out)
	trojan.RegisterOutbound(out)
	vless.RegisterOutbound(out)
	vmess.RegisterOutbound(out)
	ep := endpoint.NewRegistry()
	openvpn.RegisterEndpoint(ep)
	transports := dns.NewTransportRegistry()
	transport.RegisterHTTPS(transports)
	local.RegisterTransport(transports)
	return box.Context(ctx, in, out, ep, transports, service.NewRegistry(), certificate.NewRegistry())
}

func newPlatformTunnel() desktopSession {
	return &windowsTunnel{phase: "disconnected", elevated: windows.GetCurrentProcessToken().IsElevated()}
}

func (t *windowsTunnel) snapshotLocked() object {
	result := object{"mode": "tunnel", "state": t.phase, "needsElevation": !t.elevated}
	if t.message != "" {
		result["message"] = t.message
	}
	if t.current != nil && t.phase == "ready" {
		result["adapter"] = t.current.adapter
	}
	return result
}

func (t *windowsTunnel) state() object {
	t.mu.Lock()
	defer t.mu.Unlock()
	return t.snapshotLocked()
}

func (t *windowsTunnel) start(raw string) (object, error) {
	if !t.elevated {
		return t.state(), fmt.Errorf("Windows requires administrator approval to manage a VPN. Reopen EmberRoute as administrator.")
	}
	adapter := "EmberRoute-" + randomText(6)
	encoded, err := managedTunnelConfig(raw, adapter)
	if err != nil {
		return t.state(), err
	}
	t.mu.Lock()
	if t.current != nil {
		defer t.mu.Unlock()
		return t.snapshotLocked(), fmt.Errorf("disconnect the current tunnel first")
	}
	ctx, cancel := context.WithCancel(context.Background())
	session := &windowsTunnelSession{adapter: adapter, cancel: cancel, done: make(chan struct{})}
	t.current, t.phase, t.message = session, "connecting", ""
	result := t.snapshotLocked()
	t.mu.Unlock()
	go t.run(ctx, session, encoded)
	return result, nil
}

func (t *windowsTunnel) run(ctx context.Context, session *windowsTunnelSession, encoded []byte) {
	finalPhase, message := "disconnected", ""
	defer func() {
		session.cancel()
		clear(encoded)
		t.mu.Lock()
		t.current, t.phase, t.message = nil, finalPhase, message
		close(session.done)
		t.mu.Unlock()
	}()
	if ctx.Err() != nil {
		return
	}

	// A named event is used as a machine-wide ownership guard, not as IPC.
	// Windows closes the non-inheritable handle even if the process exits.
	name, err := windows.UTF16PtrFromString(`Global\EmberRoute.WindowsTunnel`)
	if err != nil {
		finalPhase, message = "error", "Could not obtain exclusive Windows tunnel ownership."
		return
	}
	guard, err := windows.CreateEvent(nil, 0, 0, name)
	if guard != 0 {
		defer windows.CloseHandle(guard)
	}
	if err != nil || guard == 0 {
		finalPhase, message = "error", "Could not obtain exclusive Windows tunnel ownership. Close any other EmberRoute tunnel first."
		return
	}
	if err := checkLocalTunnelAddressConflict(); err != nil {
		finalPhase, message = "error", "The managed tunnel addresses already overlap a local adapter, or Windows would not enumerate its adapters."
		return
	}

	coreCtx := managedCoreContext(ctx)
	opts, err := sbjson.UnmarshalExtendedContext[option.Options](coreCtx, encoded)
	if err != nil {
		finalPhase, message = "error", "This profile uses a feature the Windows core does not support."
		return
	}
	core, err := box.New(box.Options{Context: coreCtx, Options: opts})
	if err != nil {
		finalPhase, message = "error", "The pinned Windows VPN core could not initialize this profile."
		return
	}
	if ctx.Err() != nil {
		if core.Close() != nil {
			finalPhase, message = "error", "Windows tunnel cleanup could not be confirmed."
		}
		return
	}
	if err = core.Start(); err != nil {
		// Box.Start owns rollback on error. Never expose core errors containing
		// endpoints, account details or user paths to logs or a web renderer.
		finalPhase, message = "error", "Windows could not create the managed Wintun adapter and routing policy."
		if !adapterAbsent(session.adapter) {
			message = "Windows could not start the tunnel or confirm adapter cleanup. Check Windows network adapters before retrying."
		}
		return
	}
	if !waitAdapterReady(ctx, session.adapter) {
		closeErr := core.Close()
		if ctx.Err() == nil {
			finalPhase, message = "error", "Windows did not report the managed VPN interface and its IPv4/IPv6 addresses."
		}
		if closeErr != nil || !waitAdapterAbsent(session.adapter) {
			finalPhase, message = "error", "Windows tunnel cleanup could not be confirmed. Check Windows network adapters before retrying."
		}
		return
	}
	if ctx.Err() == nil {
		t.mu.Lock()
		if ctx.Err() == nil {
			t.phase, t.message = "ready", "Windows routing is active. Server traffic has not been verified."
		}
		t.mu.Unlock()
	}
	<-ctx.Done()
	if core.Close() != nil || !waitAdapterAbsent(session.adapter) {
		finalPhase, message = "error", "Windows tunnel cleanup could not be confirmed. Check Windows network adapters before retrying."
	}
}

func (t *windowsTunnel) stop() {
	t.mu.Lock()
	session := t.current
	if session != nil {
		t.phase, t.message = "stopping", ""
		session.cancel()
	}
	t.mu.Unlock()
	if session != nil {
		timer := time.NewTimer(12 * time.Second)
		defer timer.Stop()
		select {
		case <-session.done:
		case <-timer.C:
			// Do not report disconnected until the close path finishes.
		}
	}
}

func checkLocalTunnelAddressConflict() error {
	addresses, err := net.InterfaceAddrs()
	if err != nil {
		return err
	}
	networks := []netip.Prefix{
		netip.MustParsePrefix("172.29.65.0/30"),
		netip.MustParsePrefix("fd21:356d:7ea1::/126"),
	}
	for _, address := range addresses {
		prefix, err := netip.ParsePrefix(address.String())
		if err != nil {
			continue
		}
		for _, network := range networks {
			if network.Overlaps(prefix) {
				return fmt.Errorf("managed tunnel address collision")
			}
		}
	}
	return nil
}

func waitAdapterReady(ctx context.Context, name string) bool {
	probeCtx, cancel := context.WithTimeout(ctx, 4*time.Second)
	defer cancel()
	ticker := time.NewTicker(100 * time.Millisecond)
	defer ticker.Stop()
	for {
		if adapterReady(name) {
			return true
		}
		select {
		case <-probeCtx.Done():
			return false
		case <-ticker.C:
		}
	}
}

func adapterReady(name string) bool {
	iface, err := net.InterfaceByName(name)
	if err != nil || iface.Flags&net.FlagUp == 0 {
		return false
	}
	addresses, err := iface.Addrs()
	if err != nil {
		return false
	}
	var ipv4, ipv6 bool
	for _, address := range addresses {
		prefix, err := netip.ParsePrefix(address.String())
		if err != nil {
			continue
		}
		ipv4 = ipv4 || prefix.Addr() == netip.MustParseAddr("172.29.65.1")
		ipv6 = ipv6 || prefix.Addr() == netip.MustParseAddr("fd21:356d:7ea1::1")
	}
	return ipv4 && ipv6
}

func adapterAbsent(name string) bool {
	interfaces, err := net.Interfaces()
	if err != nil {
		return false
	}
	for _, iface := range interfaces {
		if iface.Name == name {
			return false
		}
	}
	return true
}

func waitAdapterAbsent(name string) bool {
	deadline := time.Now().Add(3 * time.Second)
	for time.Now().Before(deadline) {
		if adapterAbsent(name) {
			return true
		}
		time.Sleep(100 * time.Millisecond)
	}
	return false
}
