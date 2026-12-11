package main

import (
	"encoding/base64"
	"encoding/json"
	"fmt"
	"net/url"
	"strconv"
	"strings"
	"unicode"
)

const configLimit = 512 << 10
const groupLimit = 60

type importedProfile struct {
	Name   string `json:"name"`
	Kind   string `json:"kind"`
	Config string `json:"config"`
	Link   string `json:"link,omitempty"`
}

func decodeConfigBase64(input string) ([]byte, error) {
	if len(input) > configLimit {
		return nil, fmt.Errorf("collection exceeds 512 KB")
	}
	for _, enc := range []*base64.Encoding{base64.StdEncoding, base64.RawStdEncoding, base64.URLEncoding, base64.RawURLEncoding} {
		if d, e := enc.DecodeString(input); e == nil {
			return d, nil
		}
	}
	return nil, fmt.Errorf("could not read the encoded profile or collection")
}

func cleanCaption(input, fallback string) string {
	runes := []rune(strings.TrimSpace(strings.Map(func(r rune) rune {
		if unicode.Is(unicode.Cc, r) || unicode.Is(unicode.Cf, r) {
			return -1
		}
		return r
	}, input)))
	if len(runes) > 80 {
		runes = runes[:80]
	}
	if len(runes) == 0 {
		return fallback
	}
	return string(runes)
}

func finalProfile(p object, title, rawLink string) (importedProfile, error) {
	kind, _ := p["type"].(string)
	hostname, _ := p["server"].(string)
	raw, e := json.Marshal(p)
	if e != nil {
		return importedProfile{}, e
	}
	valid, e := parseProfile(string(raw))
	if e != nil {
		return importedProfile{}, e
	}
	raw, e = json.MarshalIndent(valid, "", "  ")
	if e != nil {
		return importedProfile{}, e
	}
	return importedProfile{cleanCaption(title, hostname), kind, string(raw), rawLink}, nil
}

func parseUserProfile(raw string) (importedProfile, error) {
	raw = strings.TrimSpace(raw)
	if strings.HasPrefix(raw, "{") {
		var p object
		if e := json.Unmarshal([]byte(raw), &p); e != nil {
			return importedProfile{}, fmt.Errorf("invalid outbound JSON")
		}
		title, _ := p["tag"].(string)
		return finalProfile(p, title, "")
	}
	if strings.HasPrefix(raw, "vmess://") {
		return parseVMessLink(raw)
	}
	u, e := url.Parse(raw)
	if e != nil || u.Opaque != "" || u.Fragment == "" && u.Host == "" {
		return importedProfile{}, fmt.Errorf("invalid or unsupported configuration")
	}
	q, e := url.ParseQuery(u.RawQuery)
	if e != nil {
		return importedProfile{}, fmt.Errorf("invalid link options")
	}
	for k, v := range q {
		if len(v) != 1 {
			return importedProfile{}, fmt.Errorf("repeated link options are unsupported")
		}
		switch u.Scheme {
		case "vless", "trojan":
			switch k {
			case "security", "type", "sni", "host", "path", "encryption", "flow":
			default:
				return importedProfile{}, fmt.Errorf("unsupported link option; use outbound JSON")
			}
		default:
			return importedProfile{}, fmt.Errorf("link options are unsupported; use outbound JSON")
		}
	}
	if u.Path != "" && u.Path != "/" {
		return importedProfile{}, fmt.Errorf("unsupported address path")
	}
	pt, e := strconv.Atoi(u.Port())
	if e != nil || u.User == nil {
		return importedProfile{}, fmt.Errorf("expected a server, port, and credentials")
	}
	credential := u.User.Username()
	p := object{"server": u.Hostname(), "server_port": pt, "type": u.Scheme}
	switch u.Scheme {
	case "vless", "trojan":
		if _, ok := u.User.Password(); ok {
			return importedProfile{}, fmt.Errorf("unexpected embedded login fields")
		}
		if u.Scheme == "vless" {
			p["uuid"] = credential
			if x := q.Get("encryption"); x != "" && x != "none" {
				return importedProfile{}, fmt.Errorf("unsupported VLESS encryption")
			}
			if x := q.Get("flow"); x != "" {
				if x != "xtls-rprx-vision" || q.Get("security") != "tls" {
					return importedProfile{}, fmt.Errorf("unsupported VLESS flow")
				}
				p["flow"] = x
			}
		} else {
			if q.Has("flow") || q.Has("encryption") {
				return importedProfile{}, fmt.Errorf("unsupported Trojan option")
			}
			p["password"] = credential
		}
		security := q.Get("security")
		if u.Scheme == "trojan" && security == "" {
			security = "tls"
		}
		switch security {
		case "", "none":
			if u.Scheme == "trojan" || q.Has("sni") {
				return importedProfile{}, fmt.Errorf("TLS is required for these options")
			}
		case "tls":
			sni := q.Get("sni")
			if sni == "" {
				sni = u.Hostname()
			}
			if !address.MatchString(sni) {
				return importedProfile{}, fmt.Errorf("invalid TLS server name")
			}
			p["tls"] = object{"enabled": true, "server_name": sni}
		default:
			return importedProfile{}, fmt.Errorf("unsupported link security; use a compatible outbound JSON profile")
		}
		switch q.Get("type") {
		case "", "tcp":
			if q.Has("path") || q.Has("host") {
				return importedProfile{}, fmt.Errorf("unexpected transport fields")
			}
		case "ws":
			ws := object{"type": "ws"}
			if x := q.Get("path"); x != "" {
				if !strings.HasPrefix(x, "/") {
					return importedProfile{}, fmt.Errorf("invalid WebSocket path")
				}
				ws["path"] = x
			}
			if x := q.Get("host"); x != "" {
				if !address.MatchString(x) {
					return importedProfile{}, fmt.Errorf("invalid WebSocket Host")
				}
				ws["headers"] = object{"Host": x}
			}
			p["transport"] = ws
		default:
			return importedProfile{}, fmt.Errorf("unsupported transport; use outbound JSON")
		}
	case "ss":
		pass, ok := u.User.Password()
		if !ok {
			b, e := decodeConfigBase64(credential)
			if e != nil {
				return importedProfile{}, e
			}
			credential, pass, ok = strings.Cut(string(b), ":")
			if !ok {
				return importedProfile{}, fmt.Errorf("invalid Shadowsocks credentials")
			}
		}
		if credential == "" || pass == "" {
			return importedProfile{}, fmt.Errorf("invalid Shadowsocks credentials")
		}
		p["type"] = "shadowsocks"
		p["method"] = credential
		p["password"] = pass
	default:
		return importedProfile{}, fmt.Errorf("unsupported profile type")
	}
	return finalProfile(p, u.Fragment, raw)
}

func parseVMessLink(raw string) (importedProfile, error) {
	payload, e := decodeConfigBase64(strings.TrimPrefix(raw, "vmess://"))
	if e != nil {
		return importedProfile{}, e
	}
	var v object
	if e = json.Unmarshal(payload, &v); e != nil {
		return importedProfile{}, fmt.Errorf("invalid VMess JSON")
	}
	for k := range v {
		switch k {
		case "v", "ps", "add", "port", "id", "aid", "scy", "net", "type", "host", "path", "tls", "sni":
		default:
			return importedProfile{}, fmt.Errorf("VMess option is unsupported; use outbound JSON")
		}
	}
	str := func(k string) string { s, _ := v[k].(string); return s }
	num := func(k string) (int, error) {
		switch x := v[k].(type) {
		case string:
			return strconv.Atoi(x)
		case float64:
			if x >= 0 && x <= 65535 && x == float64(int(x)) {
				return int(x), nil
			}
		}
		return 0, fmt.Errorf("invalid profile number")
	}
	port, e := num("port")
	if e != nil {
		return importedProfile{}, e
	}
	alter := 0
	if v["aid"] != nil && v["aid"] != "" {
		alter, e = num("aid")
		if e != nil || alter < 0 || alter > 65535 {
			return importedProfile{}, fmt.Errorf("invalid alter ID")
		}
	}
	p := object{"server": str("add"), "server_port": port, "uuid": str("id"), "type": "vmess", "alter_id": alter, "security": "auto"}
	if scy := str("scy"); scy != "" {
		p["security"] = scy
	}
	switch str("type") {
	case "", "none":
	default:
		return importedProfile{}, fmt.Errorf("unsupported VMess header type")
	}
	switch str("net") {
	case "", "tcp":
		if str("path") != "" || str("host") != "" {
			return importedProfile{}, fmt.Errorf("unexpected transport fields")
		}
	case "ws":
		ws := object{"type": "ws"}
		if x := str("path"); x != "" {
			if !strings.HasPrefix(x, "/") {
				return importedProfile{}, fmt.Errorf("invalid WebSocket path")
			}
			ws["path"] = x
		}
		if x := str("host"); x != "" {
			if !address.MatchString(x) {
				return importedProfile{}, fmt.Errorf("invalid WebSocket Host")
			}
			ws["headers"] = object{"Host": x}
		}
		p["transport"] = ws
	default:
		return importedProfile{}, fmt.Errorf("unsupported VMess transport")
	}
	switch str("tls") {
	case "", "none":
		if str("sni") != "" {
			return importedProfile{}, fmt.Errorf("unexpected TLS server name")
		}
	case "tls":
		sni := str("sni")
		if sni == "" {
			sni = str("add")
		}
		if !address.MatchString(sni) {
			return importedProfile{}, fmt.Errorf("invalid TLS server name")
		}
		p["tls"] = object{"enabled": true, "server_name": sni}
	default:
		return importedProfile{}, fmt.Errorf("unsupported VMess TLS setting")
	}
	return finalProfile(p, str("ps"), raw)
}

func parseCollection(input string) ([]importedProfile, error) {
	input = strings.TrimSpace(strings.TrimPrefix(strings.TrimSpace(input), "\ufeff"))
	if input == "" || len(input) > configLimit {
		return nil, fmt.Errorf("enter a configuration or collection up to 512 KB")
	}
	if strings.HasPrefix(input, "{") {
		p, e := parseUserProfile(input)
		if e != nil {
			return nil, e
		}
		return []importedProfile{p}, nil
	}
	var lines []string
	if strings.HasPrefix(input, "[") {
		var items []json.RawMessage
		if e := json.Unmarshal([]byte(input), &items); e != nil {
			return nil, fmt.Errorf("invalid JSON configuration collection")
		}
		for _, item := range items {
			var link string
			if json.Unmarshal(item, &link) == nil {
				lines = append(lines, link)
			} else {
				lines = append(lines, string(item))
			}
		}
	} else {
		if !strings.Contains(input, "://") {
			d, e := decodeConfigBase64(strings.Join(strings.Fields(input), ""))
			if e != nil {
				return nil, e
			}
			input = string(d)
		}
		lines = strings.Split(input, "\n")
	}
	if len(lines) > groupLimit+1 {
		return nil, fmt.Errorf("keep the collection at 60 items or fewer")
	}
	out := []importedProfile{}
	seen := map[string]bool{}
	for i, line := range lines {
		if strings.TrimSpace(line) == "" {
			continue
		}
		p, e := parseUserProfile(line)
		if e != nil {
			return nil, fmt.Errorf("item %d: %w", i+1, e)
		}
		if !seen[p.Config] {
			seen[p.Config] = true
			out = append(out, p)
		}
	}
	if len(out) == 0 || len(out) > groupLimit {
		return nil, fmt.Errorf("enter between 1 and 60 supported configurations")
	}
	return out, nil
}
