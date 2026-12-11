package app.emberroute;

import java.nio.file.*;
import java.util.Base64;
import org.json.*;

final class ProfileTest {
    private static final String UUID="11111111-2222-4333-8444-555555555555";
    private static int count;
    private static void ok(boolean b){if(!b)throw new AssertionError("case "+(count+1));count++;}
    interface Attempt{void run()throws Exception;}
    private static void reject(Attempt t)throws Exception{
        try{t.run();}catch(IllegalArgumentException|JSONException e){count++;return;}
        throw new AssertionError("unexpected accepted profile "+(count+1));
    }
    private static void fixture(Path dir,String title,Profile p)throws Exception{
        JSONObject n=new JSONObject(p.tunnel());
        ok(n.getJSONObject("route").getString("final").equals("selected") && !n.toString().contains("\"type\":\"direct\""));
        ok(Profile.saved(p.stored()).node.toString().equals(p.node.toString()));
        Files.writeString(dir.resolve(title+".json"),p.tunnel());
    }
    public static void main(String[] args)throws Exception{
        Path dir=Path.of(args[0]);Files.createDirectories(dir);
        fixture(dir,"vless",Profile.parse("Demo","vless://"+UUID+"@127.0.0.1:10090?type=tcp"));
        fixture(dir,"vless-tls-ws",Profile.parse("Demo","vless://"+UUID+"@example.test:443?security=tls&sni=example.test&type=ws&path=%2Ftunnel"));
        String vm="{\"add\":\"example.test\",\"port\":\"443\",\"id\":\""+UUID+"\",\"net\":\"tcp\",\"tls\":\"tls\"}";
        fixture(dir,"vmess",Profile.parse("Demo","vmess://"+Base64.getEncoder().encodeToString(vm.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        fixture(dir,"trojan",Profile.parse("Demo","trojan://synthetic@example.test:443?security=tls"));
        fixture(dir,"shadowsocks",Profile.parse("Demo","{\"type\":\"shadowsocks\",\"server\":\"127.0.0.1\",\"server_port\":8388,\"method\":\"aes-128-gcm\",\"password\":\"fixture-only\"}"));
        // Public test key only. Never write a real configuration to a project directory.
        String key="ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIAx4+rc30h9TKFmYvEMs0Q90G7q1TBoo66/h7q6E2Gsq";
        fixture(dir,"ssh",Profile.manual("Demo","ssh","127.0.0.1","22","user","fixture-only",key));
        reject(()->Profile.manual("Demo","ssh","127.0.0.1","22","user","fixture-only",""));
        reject(()->Profile.parse("Demo","vless://"+UUID+"@example.test?security=tls&allowInsecure=1"));
        reject(()->Profile.parse("Demo","vless://"+UUID+"@example.test?type=grpc"));
        reject(()->Profile.parse("Demo","vless://"+UUID+"@example.test?sni=a&sni=b"));
        reject(()->Profile.parse("Demo","vless://not-a-uuid@example.test:499999"));
        reject(()->Profile.parse("Demo","{\"type\":\"direct\",\"server\":\"example.test\",\"server_port\":1}"));
        reject(()->Profile.parse("Demo","{\"type\":\"ssh\",\"server\":\"127.0.0.1\",\"server_port\":22,\"user\":\"user\",\"host_key\":[\""+key+"\"],\"password\":\"test\",\"private_key_path\":\"test\"}"));
        reject(()->Profile.parse("Demo","client\nremote vpn.example.test\n<ca>\ntest\n</ca>"));
        String ov="client\ndev tun\nproto udp\nremote vpn.example.test 1194\nremote-cert-tls server\nverify-x509-name vpn.example.test name\n<ca>\ntest-ca\n</ca>\n<cert>\ntest-cert\n</cert>\n<key>\ntest-key\n</key>\n";
        Profile parsed=Profile.parse("Demo",ov);
        ok(parsed.type.equals("openvpn-client")&&parsed.port==1194&&parsed.node.getJSONObject("tls").getString("server_name").equals("vpn.example.test"));
        reject(()->Profile.parse("Demo",ov+"up ./run.sh\n"));
        reject(()->Profile.parse("Demo",ov+"remote extra.example.test 1194\n"));
        ok(Version.newer("v0.1.0-alpha.2","v0.1.0-alpha.1"));
        ok(Version.newer("v0.1.0","v0.1.0-alpha.2"));
        ok(!Version.newer("v0.1.0-alpha.3","v0.1.0"));
        ok(!Version.newer("junk","v0.1.0"));
        System.out.println("Passed "+count+" profile and version assertions");
    }
}
