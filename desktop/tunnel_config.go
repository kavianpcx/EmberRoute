package main

import (
	"encoding/json"
	"fmt"
	"regexp"
)

var tunnelName = regexp.MustCompile(`^EmberRoute-[a-f0-9]{12}$`)

// managedTunnelConfig accepts a validated single profile and always emits the
// app's fixed routing policy. No imported JSON can add a listener, routing rule,
// exception, interface choice, cache, kill switch, or logging destination.
func managedTunnelConfig(raw, name string) ([]byte, error) {
	if !tunnelName.MatchString(name) {
		return nil, fmt.Errorf("invalid internal tunnel name")
	}
	imported, err := parseUserProfile(raw)
	if err != nil {
		return nil, err
	}
	node, err := parseProfile(imported.Config)
	if err != nil {
		return nil, err
	}
	config := object{
		"log": object{"disabled": true},
		"inbounds": []object{{
			"type": "tun", "tag": "emberroute-tun", "interface_name": name,
			"address": []string{"172.29.65.1/30", "fd21:356d:7ea1::1/126"},
			"mtu":     1400, "auto_route": true, "strict_route": true, "stack": "mixed",
		}},
		"dns": object{
			"servers": []object{
				{"type": "https", "tag": "tunnel-dns", "server": "1.1.1.1", "detour": "selected"},
				{"type": "local", "tag": "bootstrap"},
			},
			"final": "tunnel-dns",
		},
		"route": object{
			"auto_detect_interface": true, "final": "selected",
			"default_domain_resolver": object{"server": "bootstrap"},
			"rules":                   []object{{"port": 53, "action": "hijack-dns"}},
		},
	}
	key := "outbounds"
	if node["type"] == "openvpn-client" {
		key = "endpoints"
	}
	config[key] = []object{node}
	return json.Marshal(config)
}
