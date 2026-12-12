package main

import (
	"encoding/json"
	"testing"
)

func TestManagedWindowsRoutes(t *testing.T) {
	data, err := managedTunnelConfig(`{"type":"vless","server":"vpn.fixture.invalid","server_port":443,"uuid":"11111111-2222-4333-8444-555555555555"}`, "EmberRoute-aabbcc112233")
	if err != nil {
		t.Fatal(err)
	}
	var cfg object
	if err := json.Unmarshal(data, &cfg); err != nil {
		t.Fatal(err)
	}
	tun := cfg["inbounds"].([]any)[0].(object)
	if len(cfg["inbounds"].([]any)) != 1 || tun["type"] != "tun" || tun["auto_route"] != true || tun["strict_route"] != true {
		t.Fatalf("unexpected managed policy: %#v", tun)
	}
	if len(tun["address"].([]any)) != 2 || tun["listen"] != nil || tun["route_exclude_address"] != nil {
		t.Fatalf("unexpected adapter exposure or routing exceptions: %#v", tun)
	}
	route := cfg["route"].(object)
	if route["final"] != "selected" || route["auto_detect_interface"] != true {
		t.Fatalf("unexpected outbound policy: %#v", route)
	}
	dns := cfg["dns"].(object)
	if dns["final"] != "tunnel-dns" || dns["servers"].([]any)[0].(object)["detour"] != "selected" {
		t.Fatalf("unexpected DNS route: %#v", dns)
	}
}

func TestManagedWindowsRejectsImportedOverrides(t *testing.T) {
	for _, raw := range []string{
		`{"type":"direct","server":"vpn.fixture.invalid","server_port":443}`,
		`{"type":"vless","server":"vpn.fixture.invalid","server_port":443,"uuid":"11111111-2222-4333-8444-555555555555","bind_interface":"Ethernet"}`,
		`{"type":"trojan","server":"vpn.fixture.invalid","server_port":443,"password":"synthetic","tls":{"insecure":true}}`,
	} {
		if _, err := managedTunnelConfig(raw, "EmberRoute-aabbcc112233"); err == nil {
			t.Fatalf("unsafe imported override accepted: %s", raw)
		}
	}
}
