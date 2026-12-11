package app.emberroute;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import org.json.*;

final class Profile {
    static final int LIMIT = 512 * 1024;
    final String name, type, host;
    final int port;
    final JSONObject node;
    private static final String EMBER_LINK="emberroute://profile/";
    String link="", group="";
    Profile withGroup(String group){this.group=group;return this;}
    static boolean isShareURI(String input){
        return input.startsWith("vless://")||input.startsWith("vmess://")||input.startsWith("trojan://")||input.startsWith("ss://");
    }
    static Profile importConfig(String name,String raw)throws Exception{
        String value=raw.trim();
        if(value.startsWith(EMBER_LINK)){
            if(value.length()>LIMIT)throw new IllegalArgumentException("Config is too large.");
            Profile imported=saved(new String(Base64.getUrlDecoder().decode(value.substring(EMBER_LINK.length())),StandardCharsets.UTF_8));
            return new Profile(name.trim().isEmpty()?imported.name:name,imported.node);
        }
        if(name.trim().isEmpty()||name.matches("Server [0-9]+")){
            String label="";
            try{
                if(value.startsWith("vmess://")){
                    String body=value.substring(8);
                    byte[] bytes;
                    try{bytes=Base64.getDecoder().decode(body);}catch(IllegalArgumentException ex){bytes=Base64.getUrlDecoder().decode(body);}
                    label=new JSONObject(new String(bytes,StandardCharsets.UTF_8)).optString("ps","");
                }else{label=new URI(value).getFragment();}
            }catch(Exception ignored){}
            if(label!=null){
                label=label.replaceAll("\\p{Cntrl}"," ").trim();
                if(!label.isEmpty())name=label.substring(0,Math.min(80,label.length()));
            }
            if(name.trim().isEmpty())name="Imported profile";
        }
        Profile result=parse(name,value);
        if(isShareURI(value))result.link=value;
        return result;
    }
    String shareLink()throws Exception{
        if(isShareURI(link))return link;
        return EMBER_LINK+Base64.getUrlEncoder().withoutPadding().encodeToString(obj("name",name,"node",node).toString().getBytes(StandardCharsets.UTF_8));
    }
    private static JSONObject obj(Object... a) throws JSONException {
        JSONObject o = new JSONObject();
        for (int i = 0; i < a.length; i += 2) o.put((String)a[i], a[i+1]);
        return o;
    }
    private static JSONArray arr(Object... values) {
        JSONArray a = new JSONArray();
        for (Object x : values) a.put(x);
        return a;
    }
    Profile(String name, JSONObject node) throws Exception {
        this.name = name.trim();
        if (this.name.isEmpty() || this.name.length() > 80) throw new IllegalArgumentException("Enter a name of 1–80 characters.");
        this.node = new JSONObject(node.toString());
        this.type = this.node.getString("type");
        this.host = this.node.getString("server").trim();
        this.port = this.node.getInt("server_port");
        if (!host.matches("[A-Za-z0-9.:-]{1,253}") || port < 1 || port > 65535)
            throw new IllegalArgumentException("Check the server address and port.");
        switch(type) {
            case "vless": case "vmess":
                if (!this.node.getString("uuid").matches("[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}"))
                    throw new IllegalArgumentException("Enter a valid UUID.");
                break;
            case "trojan": case "shadowsocks":
                if (node.getString("password").isEmpty()) throw new IllegalArgumentException("A password is required.");
                break;
            case "ssh":
                JSONArray keys = node.optJSONArray("host_key");
                if (keys == null || keys.length() == 0 || !keys.optString(0).matches("(ssh-|ecdsa-)[A-Za-z0-9@._-]+ [A-Za-z0-9+/=]+( .*)?"))
                    throw new IllegalArgumentException("Paste a trusted SSH server public host key.");
                if (node.optString("user").isEmpty() || (node.optString("password").isEmpty() && node.optString("private_key").isEmpty()))
                    throw new IllegalArgumentException("Enter an SSH username and password or private key.");
                break;
            case "openvpn-client":
                JSONObject tls = this.node.getJSONObject("tls");
                if (tls.optJSONArray("certificate") == null || tls.optJSONArray("certificate").length() == 0 ||
                    tls.optString("server_name").isEmpty() || !"tls".equals(node.optString("mode","tls")))
                    throw new IllegalArgumentException("OpenVPN needs an inline CA certificate and a verified server name.");
                tls.put("remote_certificate_tls", "server");
                tls.put("version_min", "1.2");
                this.node.put("system", false).put("mode","tls").put("allow_compression","no");
                break;
            default: throw new IllegalArgumentException("This profile type is not enabled.");
        }
        rejectUnsafe(this.node);
        this.node.put("tag","selected");
    }
    private static void rejectUnsafe(JSONObject o) throws JSONException {
        for (java.util.Iterator<String> it=o.keys();it.hasNext();) {
            String key=it.next();
            if (key.endsWith("_path") || key.equals("detour") || key.equals("bind_interface") ||
                key.equals("local_address") || key.equals("routing_mark") || key.equals("insecure") ||
                key.equals("listen") || key.equals("servers"))
                throw new IllegalArgumentException("Unsupported or unsafe option: " + key);
            Object value=o.get(key);
            if (value instanceof JSONObject) rejectUnsafe((JSONObject)value);
            else if(value instanceof JSONArray) {
                JSONArray a=(JSONArray)value;
                for(int i=0;i<a.length();i++) if(a.get(i) instanceof JSONObject) rejectUnsafe(a.getJSONObject(i));
            }
        }
    }
    String stored() throws JSONException { return obj("name",name,"node",node,"link",link,"group",group).toString(); }
    static Profile saved(String data) throws Exception {
        JSONObject o=new JSONObject(data);
        Profile p=new Profile(o.getString("name"),o.getJSONObject("node"));
        String source=o.optString("link");if(isShareURI(source)&&source.length()<=LIMIT)p.link=source;
        p.group=o.optString("group");return p;
    }
    static Profile manual(String name,String type,String host,String port,String user,String secret,String proof) throws Exception {
        JSONObject n=obj("type",type,"server",host.trim(),"server_port",Integer.parseInt(port.trim()));
        switch(type) {
            case "ssh":
                n.put("user",user.trim()).put("host_key",arr(proof.trim()));
                n.put(secret.contains("PRIVATE KEY")?"private_key":"password",secret);
                break;
            case "vless": case "vmess":
                n.put("uuid",secret.trim());
                if (type.equals("vmess")) n.put("security","auto");
                if (!proof.isEmpty()) n.put("tls",obj("enabled",true,"server_name",proof.trim()));
                break;
            case "trojan":
                n.put("password",secret).put("tls",obj("enabled",true,"server_name",proof.isEmpty()?host.trim():proof.trim()));
                break;
            default: throw new IllegalArgumentException("Choose a supported manual profile type.");
        }
        return new Profile(name,n);
    }
    static Profile parse(String name,String raw) throws Exception {
        String s=raw.trim();
        if(s.isEmpty() || s.length()>LIMIT) throw new IllegalArgumentException("Pick one UTF‑8 profile, up to 512 KB.");
        if(s.startsWith("{")) return new Profile(name,new JSONObject(s));
        if(s.matches("(?s).*(?:^|\\n)\\s*<ca>.*")) return openVpn(name,s);
        if(s.startsWith("vmess://")){
            byte[] data;
            try { data=Base64.getDecoder().decode(s.substring(8)); }
            catch(IllegalArgumentException ex) { data=Base64.getUrlDecoder().decode(s.substring(8)); }
            JSONObject j=new JSONObject(new String(data, StandardCharsets.UTF_8));
            if(j.optInt("aid",0)!=0) throw new IllegalArgumentException("Legacy VMess alterId is not supported.");
            JSONObject n=obj("type","vmess","server",j.getString("add"),"server_port",j.getInt("port"),"uuid",j.getString("id"),"security","auto");
            String tls=j.optString("tls","");
            if (!tls.isEmpty()&&!tls.equals("tls")) throw new IllegalArgumentException("Unrecognized VMess TLS setting.");
            if(tls.equals("tls")) n.put("tls",obj("enabled",true,"server_name",j.optString("sni",j.getString("add"))));
            addTransport(n,j.optString("net","tcp"),j.optString("path","/"),j.optString("host",""));
            return new Profile(name,n);
        }
        if(s.startsWith("ss://"))return shadowsocks(name,s);
        URI u=new URI(s);
        String scheme=u.getScheme();
        if("vless".equals(scheme)||"trojan".equals(scheme)){
            if(u.getHost()==null||u.getUserInfo()==null) throw new IllegalArgumentException("The link lacks a valid server or credential.");
            Map<String,String> p=new HashMap<>();
            if(u.getRawQuery()!=null) for(String part:u.getRawQuery().split("&")){
                int sep=part.indexOf('=');
                String k=decode(sep<0?part:part.substring(0,sep)),v=sep<0?"":decode(part.substring(sep+1));
                if(!java.util.Arrays.asList("type","security","encryption","sni","flow","path","host","fp","pbk","sid","alpn","headerType").contains(k))
                    throw new IllegalArgumentException("Unsupported share-link option: "+k);
                if(p.put(k,v)!=null) throw new IllegalArgumentException("Duplicate share-link option.");
            }
            if(!"none".equals(p.getOrDefault("encryption","none")) || !"none".equals(p.getOrDefault("headerType","none")))
                throw new IllegalArgumentException("Unsupported encryption or transport header.");
            JSONObject n=obj("type",scheme,"server",u.getHost().replace("[","").replace("]",""),"server_port",u.getPort()<0?443:u.getPort(),
                "vless".equals(scheme)?"uuid":"password",u.getUserInfo());
            if(p.containsKey("flow")) n.put("flow",p.get("flow"));
            String sec=p.getOrDefault("security","trojan".equals(scheme)?"tls":"none");
            if(sec.equals("tls")||sec.equals("reality")){
                JSONObject tls=obj("enabled",true,"server_name",p.getOrDefault("sni",u.getHost()));
                if(p.containsKey("alpn")) tls.put("alpn",arr((Object[])p.get("alpn").split(",")));
                if(p.containsKey("fp")||sec.equals("reality")) tls.put("utls",obj("enabled",true,"fingerprint",p.getOrDefault("fp","chrome")));
                if(sec.equals("reality")) tls.put("reality",obj("enabled",true,"public_key",p.get("pbk"),"short_id",p.getOrDefault("sid","")));
                n.put("tls",tls);
            } else if(!sec.equals("none")||scheme.equals("trojan")) throw new IllegalArgumentException("Unsupported TLS setting.");
            addTransport(n,p.getOrDefault("type","tcp"),p.getOrDefault("path","/"),p.getOrDefault("host",""));
            return new Profile(name,n);
        }
        throw new IllegalArgumentException("Use a VLESS, VMess or Trojan link, or a supported sing-box JSON profile object.");
    }
    // A conservative inline TLS subset; reject directives that would silently change behavior.
    private static Profile openVpn(String name,String raw)throws Exception {
        Map<String,StringBuilder> blocks=new HashMap<>();
        String block=null,host="",port="1194",network="udp",verify="";
        JSONObject n=obj("type","openvpn-client","mode","tls");
        for(String line:raw.split("\\r?\\n")){
            String t=line.trim();
            if(block!=null){
                if(t.equals("</"+block+">"))block=null;
                else blocks.get(block).append(line).append('\n');
                continue;
            }
            if(t.isEmpty()||t.startsWith("#")||t.startsWith(";"))continue;
            if(t.matches("<(?:ca|cert|key|tls-auth|tls-crypt)>")){
                block=t.substring(1,t.length()-1);
                if(blocks.put(block,new StringBuilder())!=null)throw new IllegalArgumentException("Duplicate inline OpenVPN block.");
                continue;
            }
            String[] p=t.split("\\s+");
            switch(p[0]){
                case "client": case "tls-client": case "nobind": case "persist-key": case "persist-tun":
                case "auth-nocache": case "verb": case "resolv-retry": case "explicit-exit-notify": break;
                case "dev": if(p.length!=2||!p[1].equals("tun"))throw unsupported(p[0]);break;
                case "proto":
                    if(p.length!=2||!p[1].matches("udp[46]?|tcp(?:[46])?-client"))throw unsupported(p[0]);
                    network=p[1].startsWith("udp")?"udp":"tcp";break;
                case "remote":
                    if(!host.isEmpty()||p.length<2||p.length>3)throw unsupported(p[0]);
                    host=p[1];if(p.length==3)port=p[2];break;
                case "verify-x509-name":
                    if(p.length!=3||!p[2].equals("name"))throw unsupported(p[0]);
                    verify=p[1];break;
                case "remote-cert-tls": if(p.length!=2||!p[1].equals("server"))throw unsupported(p[0]);break;
                case "cipher": case "auth": if(p.length!=2)throw unsupported(p[0]);n.put(p[0],p[1]);break;
                case "data-ciphers": if(p.length!=2)throw unsupported(p[0]);n.put("data_ciphers",arr((Object[])p[1].split(":")));break;
                case "key-direction": if(p.length!=2||!p[1].matches("[01]"))throw unsupported(p[0]);n.put("key_direction",p[1]);break;
                default: throw unsupported(p[0]);
            }
        }
        if(block!=null||host.isEmpty()||verify.isEmpty()||!blocks.containsKey("ca")||
            !(blocks.containsKey("cert")&&blocks.containsKey("key")))
            throw new IllegalArgumentException("OpenVPN import needs one server, verify-x509-name, and inline CA, client certificate and client key.");
        JSONObject tls=obj("server_name",verify,"certificate",arr(blocks.get("ca").toString()),
            "client_certificate",arr(blocks.get("cert").toString()),"client_key",arr(blocks.get("key").toString()));
        if(blocks.containsKey("tls-auth")&&blocks.containsKey("tls-crypt"))throw unsupported("tls-auth + tls-crypt");
        for(String wrap:java.util.Arrays.asList("tls-auth","tls-crypt")){
            if(blocks.containsKey(wrap))tls.put("control_wrap",obj("type",wrap,"key",arr(blocks.get(wrap).toString())));
        }
        n.put("server",host).put("server_port",Integer.parseInt(port)).put("network",network).put("tls",tls);
        return new Profile(name,n);
    }
    private static IllegalArgumentException unsupported(String key){
        return new IllegalArgumentException("This OpenVPN profile uses an unsupported directive: "+key.replaceAll("[^A-Za-z0-9_-]","?"));
    }
    private static String credential64(String text){
        byte[] decoded;
        try{decoded=Base64.getUrlDecoder().decode(text);}catch(IllegalArgumentException ex){decoded=Base64.getDecoder().decode(text);}
        return new String(decoded,StandardCharsets.UTF_8);
    }
    private static Profile shadowsocks(String name,String link)throws Exception{
        String encoded=link.substring(5).split("#",2)[0];
        if(encoded.contains("?"))throw new IllegalArgumentException("Shadowsocks plugins and extensions are not enabled.");
        if(!encoded.contains("@"))encoded=credential64(encoded);
        URI u=new URI("ss://"+encoded);
        if(u.getHost()==null||u.getPort()<1||u.getUserInfo()==null||u.getFragment()!=null||
            (u.getPath()!=null&&!u.getPath().isEmpty()&&!u.getPath().equals("/"))||u.getQuery()!=null)
            throw new IllegalArgumentException("The Shadowsocks link lacks a valid server, port or credential.");
        String secret=u.getUserInfo();if(!secret.contains(":"))secret=credential64(secret);
        String[] parts=secret.split(":",2);
        if(parts.length!=2||!parts[0].matches("(?:(?:aes-(?:128|192|256)-gcm|chacha20-ietf-poly1305|xchacha20-ietf-poly1305)|2022-blake3-(?:aes-128-gcm|aes-256-gcm|chacha20-poly1305))"))
            throw new IllegalArgumentException("This Shadowsocks cipher is not enabled.");
        return new Profile(name,obj("type","shadowsocks","server",u.getHost().replace("[","").replace("]",""),"server_port",u.getPort(),"method",parts[0],"password",parts[1]));
    }
    private static String decode(String s) throws Exception { return URLDecoder.decode(s,StandardCharsets.UTF_8.name()); }
    private static void addTransport(JSONObject n,String type,String path,String host) throws Exception {
        if(type.isEmpty()||type.equals("tcp")) return;
        if(!type.equals("ws")) throw new IllegalArgumentException("Share links support TCP and WebSocket. Use JSON for other transports.");
        JSONObject tr=obj("type","ws","path",path);
        if(!host.isEmpty()) tr.put("headers",obj("Host",host));
        n.put("transport",tr);
    }
    String tunnel() throws Exception {
        boolean ovpn=type.equals("openvpn-client");
        JSONObject cfg=obj("log",obj("disabled",true),
            "dns",obj("servers",arr(obj("type","https","tag","tunnel-dns","server","1.1.1.1","detour","selected")),"final","tunnel-dns"),
            "inbounds",arr(obj("type","tun","tag","android-tun","address",arr("172.29.65.1/30","fd21:356d:7ea1::1/126"),
                "mtu",1400,"auto_route",true,"strict_route",true,"stack","gvisor")),
            "route",obj("rules",arr(obj("port",53,"action","hijack-dns")),"final","selected","auto_detect_interface",true,
                "default_domain_resolver",obj("server","bootstrap")));
        cfg.getJSONObject("dns").getJSONArray("servers").put(obj("type","local","tag","bootstrap"));
        cfg.put(ovpn?"endpoints":"outbounds",arr(node));
        return cfg.toString();
    }
}
