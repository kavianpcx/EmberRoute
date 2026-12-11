package main

import (
	"encoding/json"
	"fmt"
	"regexp"
	"strings"
)

type object = map[string]any

var address = regexp.MustCompile(`^[A-Za-z0-9.:-]{1,253}$`)
var uuid = regexp.MustCompile(`^[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}$`)
var sshPin = regexp.MustCompile(`^(ssh-|ecdsa-)[A-Za-z0-9@._-]+ [A-Za-z0-9+/=]+( .*)?$`)

func parseProfile(s string) (object, error) {
	if len(s) > 512<<10 {
		return nil, fmt.Errorf("profile exceeds 512 KB")
	}
	var p object
	if err := json.Unmarshal([]byte(s), &p); err != nil {
		return nil, fmt.Errorf("paste one sing-box outbound or OpenVPN endpoint JSON object")
	}
	host, _ := p["server"].(string)
	port, _ := p["server_port"].(float64)
	if !(address.MatchString(host) && port >= 1 && port <= 65535 && port == float64(int(port))) {
		return nil, fmt.Errorf("check the server address and port")
	}
	kind, _ := p["type"].(string)
	value := func(k string) string { s, _ := p[k].(string); return s }
	switch kind {
	case "vless", "vmess":
		if !uuid.MatchString(value("uuid")) {
			return nil, fmt.Errorf("a valid UUID is required")
		}
	case "trojan", "shadowsocks":
		if value("password") == "" {
			return nil, fmt.Errorf("a password is required")
		}
	case "ssh":
		keys, _ := p["host_key"].([]any)
		if len(keys) == 0 {
			return nil, fmt.Errorf("a trusted SSH host key is required")
		}
		for _, k := range keys {
			key, _ := k.(string)
			if !sshPin.MatchString(key) {
				return nil, fmt.Errorf("every SSH host key must be pinned explicitly")
			}
		}
		if value("user") == "" || (value("password") == "" && value("private_key") == "") {
			return nil, fmt.Errorf("enter an SSH username and password or private key")
		}
	case "openvpn-client":
		tls, _ := p["tls"].(object)
		name, _ := tls["server_name"].(string)
		ca, _ := tls["certificate"].([]any)
		if (value("mode") != "" && value("mode") != "tls") || !address.MatchString(name) || len(ca) == 0 {
			return nil, fmt.Errorf("OpenVPN needs TLS, a verified server name and inline CA")
		}
		tls["remote_certificate_tls"] = "server"
		tls["version_min"] = "1.2"
		p["mode"] = "tls"
		p["system"] = false
		p["allow_compression"] = "no"
	default:
		return nil, fmt.Errorf("unsupported profile type")
	}
	if err := checkValues(p); err != nil {
		return nil, err
	}
	p["tag"] = "selected"
	return p, nil
}
func checkValues(value any) error {
	switch v := value.(type) {
	case object:
		for k, o := range v {
			if strings.HasSuffix(k, "_path") || k == "detour" || k == "insecure" || k == "listen" || k == "routing_mark" || k == "bind_interface" || k == "local_address" || k == "servers" || k == "outbounds" || k == "inbounds" || k == "endpoints" || k == "experimental" || k == "domain_resolver" {
				return fmt.Errorf("profile contains an option not allowed in a managed tunnel")
			}
			if err := checkValues(o); err != nil {
				return err
			}
		}
	case []any:
		for _, o := range v {
			if err := checkValues(o); err != nil {
				return err
			}
		}
	}
	return nil
}
func config(p object, port int, secret string) ([]byte, error) {
	key := "outbounds"
	if p["type"] == "openvpn-client" {
		key = "endpoints"
	}
	c := object{
		"log":      object{"disabled": true},
		"inbounds": []object{{"type": "socks", "tag": "local", "listen": "127.0.0.1", "listen_port": port, "users": []object{{"username": "ember", "password": secret}}}},
		"route":    object{"final": "selected"}, key: []object{p},
	}
	return json.Marshal(c)
}
