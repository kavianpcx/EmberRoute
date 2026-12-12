//go:build windows && ember_wintun_smoke

package main

import (
	"net"
	"net/netip"
	"testing"
	"time"

	tun "github.com/sagernet/sing-tun"
	"golang.org/x/sys/windows"
)

func TestWindowsIsolatedWintunAdapter(t *testing.T) {
	if !windows.GetCurrentProcessToken().IsElevated() {
		t.Fatal("bounded Wintun smoke requires approved administrator runner")
	}
	// TEST-NET-1 /32 on an ephemeral adapter only. No default routes,
	// route include/exclude rules, DNS, forwarding traffic or remote peer.
	testAddress := netip.MustParsePrefix("192.0.2.191/32")
	addrs, err := net.InterfaceAddrs()
	if err != nil {
		t.Fatal(err)
	}
	for _, address := range addrs {
		prefix, err := netip.ParsePrefix(address.String())
		if err == nil && prefix.Overlaps(testAddress) {
			t.Fatal("test address already in use; refusing to modify machine")
		}
	}
	name := "EmberRoute-QA-" + randomText(5)
	device, err := tun.New(tun.Options{
		Name: name, MTU: 1400, Inet4Address: []netip.Prefix{testAddress},
		AutoRoute: false, StrictRoute: false, DNSMode: tun.DNSModeDisabled,
	})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() {
		if err := device.Close(); err != nil {
			t.Errorf("close test adapter: %v", err)
		}
		if !waitAdapterAbsent(name) {
			t.Error("test adapter remained after close")
		}
	})
	// NativeTun.Start returns before route/wfp work since AutoRoute is false.
	if err := device.Start(); err != nil {
		t.Fatal(err)
	}
	deadline := time.Now().Add(5 * time.Second)
	for time.Now().Before(deadline) {
		if iface, err := net.InterfaceByName(name); err == nil && iface.Flags&net.FlagUp != 0 {
			addrs, _ := iface.Addrs()
			for _, addr := range addrs {
				if addr.String() == testAddress.String() {
					return
				}
			}
		}
		time.Sleep(100 * time.Millisecond)
	}
	t.Fatal("test adapter address not visible to Windows")
}
