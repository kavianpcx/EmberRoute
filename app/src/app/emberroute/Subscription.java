package app.emberroute;

import java.io.*;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

final class Subscription {
    private static final int MAX_BYTES=256*1024;
    static final int MAX_PROFILES=96, MAX_GROUPS=12;
    final String id, name, url;
    final long lastRefresh;
    Subscription(String id,String name,String url,long lastRefresh)throws Exception {
        this.id=id;this.name=name.trim();this.url=url.trim();this.lastRefresh=lastRefresh;
        if(!id.matches("[A-Za-z0-9-]{1,60}")||this.name.isEmpty()||this.name.length()>80)
            throw new IllegalArgumentException("Enter a subscription name of 1–80 characters.");
        URI target=new URI(this.url);
        if(this.url.length()>4096||!"https".equalsIgnoreCase(target.getScheme())||target.getHost()==null||
                target.getRawUserInfo()!=null||target.getRawFragment()!=null||
                (target.getPort()!=-1&&(target.getPort()<1||target.getPort()>65535)))
            throw new IllegalArgumentException("Use an HTTPS subscription URL without embedded login details.");
    }
    static Subscription create(String name,String url)throws Exception{
        return new Subscription(UUID.randomUUID().toString(),name,url,0);
    }
    Subscription refreshed()throws Exception{return new Subscription(id,name,url,System.currentTimeMillis());}
    JSONObject json()throws Exception{return new JSONObject().put("id",id).put("name",name).put("url",url).put("lastRefresh",lastRefresh);}
    static Subscription from(JSONObject x)throws Exception{return new Subscription(x.getString("id"),x.getString("name"),x.getString("url"),x.optLong("lastRefresh"));}
    List<Profile> fetch()throws Exception {
        HttpsURLConnection c=(HttpsURLConnection)new URI(url).toURL().openConnection();
        c.setInstanceFollowRedirects(false);c.setConnectTimeout(6000);c.setReadTimeout(6000);
        c.setUseCaches(false);c.setRequestProperty("Accept","text/plain, application/octet-stream");
        c.setRequestProperty("User-Agent","EmberRoute");
        try{
            if(c.getResponseCode()!=200||c.getContentLengthLong()>MAX_BYTES)
                throw new IOException("Subscription not reachable as a direct HTTPS list.");
            try(InputStream in=c.getInputStream()){
                ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] part=new byte[4096];int n;
                while((n=in.read(part))!=-1){if(out.size()+n>MAX_BYTES)throw new IOException("Subscription is too large.");out.write(part,0,n);}
                return parse(utf8(out.toByteArray()),id);
            }
        }finally{c.disconnect();}
    }
    private static String utf8(byte[] bytes)throws Exception{
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
    }
    static List<Profile> parse(String data,String group)throws Exception{
        if(data.getBytes(StandardCharsets.UTF_8).length>MAX_BYTES)throw new IllegalArgumentException("Subscription is too large.");
        String text=data.replace("\ufeff","").trim();
        if(!text.contains("://")){
            String compact=text.replaceAll("\\s","");
            byte[] decoded;
            try{decoded=Base64.getDecoder().decode(compact);}catch(IllegalArgumentException ex){decoded=Base64.getUrlDecoder().decode(compact);}
            text=utf8(decoded).trim();
        }
        List<Profile> rows=new ArrayList<>();Set<String> seen=new HashSet<>();int n=0;
        for(String line:text.split("\\r?\\n")){
            if(++n>512)throw new IllegalArgumentException("Subscription contains too many lines.");
            String link=line.trim();if(link.isEmpty()||link.startsWith("#"))continue;
            Profile row;
            try{
                if(!Profile.isShareURI(link))continue;
                row=Profile.importConfig("Server "+(rows.size()+1),link);
            }catch(Exception unsupported){continue;}
            if(seen.add(row.node.toString()))rows.add(row.withGroup(group));
            if(rows.size()>MAX_PROFILES)throw new IllegalArgumentException("Subscription contains more than 96 supported profiles.");
        }
        if(rows.isEmpty())throw new IllegalArgumentException("No supported VLESS, VMess, Trojan or Shadowsocks links were found.");
        return rows;
    }
}
