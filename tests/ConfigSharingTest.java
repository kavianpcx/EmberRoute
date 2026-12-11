package app.emberroute;

import com.google.zxing.*;
import com.google.zxing.common.*;
import com.google.zxing.qrcode.*;
import java.util.*;

final class ConfigSharingTest {
    private static void require(boolean b){if(!b)throw new AssertionError();}
    private interface Checked {void run()throws Exception;}
    private static void rejects(Checked op)throws Exception{try{op.run();}catch(Exception expected){return;}throw new AssertionError("Invalid input accepted");}
    public static void main(String[] args)throws Exception{
        String link="vless://11111111-2222-4333-8444-555555555555@fixture.test:443?security=tls#Local%20fixture";
        Profile imported=Profile.importConfig("",link);
        require(imported.name.equals("Local fixture")&&imported.shareLink().equals(link));
        require(Profile.saved(imported.stored()).shareLink().equals(link));
        Profile manual=Profile.manual("Manual","vless","fixture.test","443","","11111111-2222-4333-8444-555555555555","fixture.test");
        String appLink=manual.shareLink();
        require(appLink.startsWith("emberroute://profile/")&&Profile.importConfig("",appLink).node.toString().equals(manual.node.toString()));
        require(Profile.importConfig("",appLink).name.equals("Manual"));
        String ss="ss://"+Base64.getUrlEncoder().withoutPadding().encodeToString("aes-256-gcm:synthetic".getBytes(java.nio.charset.StandardCharsets.UTF_8))+"@fixture.test:8388#SS";
        require(Profile.importConfig("",ss).node.getString("method").equals("aes-256-gcm"));
        rejects(()->Profile.importConfig("",ss.replace("#","?plugin=unsupported#")));
        String collection=link+"\n"+link+"\n"+ss+"\ninvalid\n";
        List<Profile> rows=Subscription.parse(collection,"group");
        require(rows.size()==2&&rows.get(1).group.equals("group"));
        require(Profile.saved(rows.get(1).stored()).group.equals("group"));
        require(Subscription.parse(Base64.getEncoder().encodeToString(collection.getBytes(java.nio.charset.StandardCharsets.UTF_8)),"group").size()==2);
        rejects(()->Subscription.create("Test","http://fixture.test"));rejects(()->Subscription.create("Test","https://user:pass@fixture.test"));
        rejects(()->Subscription.parse("https://fixture.test","group"));
        Subscription s=Subscription.create("Test","https://fixture.test/sub?secret=synthetic");
        require(Subscription.from(s.json()).url.equals(s.url));
        BitMatrix m=new QRCodeWriter().encode(link,BarcodeFormat.QR_CODE,420,420);
        int[] pixels=new int[m.getWidth()*m.getHeight()];
        for(int y=0;y<m.getHeight();y++)for(int x=0;x<m.getWidth();x++)pixels[y*m.getWidth()+x]=m.get(x,y)?0xff000000:0xffffffff;
        String decoded=new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(m.getWidth(),m.getHeight(),pixels)))).getText();
        require(decoded.equals(link));
        System.out.println("PASS: config/share round trips, Shadowsocks SIP002, plain/base64 feeds, dedupe, HTTPS-only policy, QR pixel round trip");
    }
}
