package app.emberroute;
import android.app.*;
import android.app.Notification;
import android.content.*;
import android.net.*;
import android.os.*;
import io.nekohasekai.libbox.*;
import java.net.*;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class TunnelService extends VpnService {
    static final String START="app.emberroute.START", STOP="app.emberroute.STOP", CHANGE="app.emberroute.STATE";
    static volatile String state="idle";
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private CommandServer engine;
    private ParcelFileDescriptor tun;
    private ConnectivityManager.NetworkCallback monitor;
    private boolean destroyed;
    private static boolean setup;
    private void state(String value){state=value;sendBroadcast(new Intent(CHANGE).setPackage(getPackageName()));}
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent==null||STOP.equals(intent.getAction())){worker.execute(()->close("idle"));return START_NOT_STICKY;}
        if(!START.equals(intent.getAction())){stopSelf();return START_NOT_STICKY;}
        startForeground(1,notification());
        int index=intent.getIntExtra("profile",-1);
        worker.execute(()->connect(index));
        return START_NOT_STICKY;
    }
    private Notification notification(){
        NotificationManager m=getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel("tunnel","Tunnel",NotificationManager.IMPORTANCE_LOW));
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,TunnelService.class).setAction(STOP),PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,"tunnel").setSmallIcon(R.drawable.ember).setContentTitle("EmberRoute")
            .setContentText("Tunnel service is running").setContentIntent(open).setOngoing(true)
            .addAction(new Notification.Action.Builder(null,"Disconnect",stop).build()).build();
    }
    private void connect(int index){
        try {
            if(engine!=null) return;
            state("connecting");
            if(prepare(this)!=null) throw new IllegalStateException();
            Profile profile=new ProfileStore(this).load().get(index);
            if(!setup) {
                SetupOptions o=new SetupOptions();
                o.setBasePath(getNoBackupFilesDir().getAbsolutePath());
                o.setWorkingPath(getNoBackupFilesDir().getAbsolutePath());
                o.setTempPath(getCacheDir().getAbsolutePath());
                o.setLogMaxLines(0);
                Libbox.setup(o);
                setup=true;
            }
            String config=profile.tunnel();
            Libbox.checkConfig(config);
            CommandServerHandler handler=(CommandServerHandler)Proxy.newProxyInstance(getClassLoader(),new Class[]{CommandServerHandler.class},(a,m,v)->{
                if(m.getName().equals("serviceStop"))worker.execute(()->close("idle"));
                if(m.getName().equals("getSystemProxyStatus"))return new SystemProxyStatus();
                if(m.getName().equals("connectSSHAgent"))return -1;
                return null;
            });
            PlatformInterface platform=(PlatformInterface)Proxy.newProxyInstance(getClassLoader(),new Class[]{PlatformInterface.class},(a,m,v)->{
                switch(m.getName()) {
                    case "usePlatformAutoDetectInterfaceControl": return true;
                    case "autoDetectInterfaceControl":
                        if(!protect((Integer)v[0])) throw new IllegalStateException("Could not protect the remote socket.");
                        return null;
                    case "openTun": return open((TunOptions)v[0]);
                    case "getInterfaces": return interfaces();
                    case "findConnectionOwner":
                        // libbox requires an error if no owner can be returned. A successful
                        // null result is dereferenced by its Android platform wrapper.
                        throw new IllegalStateException("Connection owner lookup is not supported.");
                    case "startDefaultInterfaceMonitor": startMonitor((InterfaceUpdateListener)v[0]);return null;
                    case "closeDefaultInterfaceMonitor": stopMonitor();return null;
                    case "tailscaleHostname": return "emberroute";
                    default: return m.getReturnType()==boolean.class?false:null;
                }
            });
            engine=Libbox.newCommandServer(handler,platform);
            engine.start();
            engine.startOrReloadService(config,new OverrideOptions());
            if(tun==null)throw new IllegalStateException();
            state("ready");
        } catch(Exception|LinkageError failure){close("error");}
    }
    private int open(TunOptions opt)throws Exception {
        Builder b=new Builder().setSession("EmberRoute").setMtu(opt.getMTU()).setBlocking(false);
        add(b,opt.getInet4Address(),false);add(b,opt.getInet6Address(),false);
        if(!opt.getAutoRoute())throw new IllegalArgumentException("Automatic routing is required.");
        add(b,opt.getInet4RouteRange(),true);add(b,opt.getInet6RouteRange(),true);
        StringIterator dns=opt.getDNSServerAddress();
        if(dns!=null)while(dns.hasNext())b.addDnsServer(dns.next());
        ParcelFileDescriptor next=b.establish();
        if(next==null)throw new IllegalStateException("Android did not create the tunnel.");
        if(tun!=null)tun.close();
        tun=next;return tun.getFd();
    }
    private static void add(Builder b,RoutePrefixIterator it,boolean route){
        while(it!=null&&it.hasNext()){RoutePrefix p=it.next();if(route)b.addRoute(p.address(),p.prefix());else b.addAddress(p.address(),p.prefix());}
    }
    private ConnectivityManager cm(){return getSystemService(ConnectivityManager.class);}
    private void startMonitor(InterfaceUpdateListener l){
        stopMonitor();
        monitor=new ConnectivityManager.NetworkCallback(){
            @Override public void onLinkPropertiesChanged(Network n,LinkProperties p){report(l);}
            @Override public void onLost(Network n){report(l);}
        };
        cm().registerNetworkCallback(new NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(),monitor);
        report(l);
    }
    private void report(InterfaceUpdateListener listener){
        try{
            Network n=cm().getActiveNetwork();
            if(n!=null && cm().getNetworkCapabilities(n)!=null && cm().getNetworkCapabilities(n).hasTransport(NetworkCapabilities.TRANSPORT_VPN)) n=null;
            if(n==null){for(Network candidate:cm().getAllNetworks()){
                NetworkCapabilities c=cm().getNetworkCapabilities(candidate);
                if(c!=null&&c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)&&c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)){n=candidate;break;}
            }}
            LinkProperties p=n==null?null:cm().getLinkProperties(n);
            java.net.NetworkInterface i=p!=null&&p.getInterfaceName()!=null?java.net.NetworkInterface.getByName(p.getInterfaceName()):null;
            listener.updateDefaultInterface(i==null?"":i.getName(),i==null?-1:i.getIndex(),n!=null&&cm().isActiveNetworkMetered(),false);
        }catch(Exception ignored){}
    }
    private static StringIterator strings(ArrayList<String> values){
        Iterator<String> i=values.iterator();
        return new StringIterator(){public int len(){return values.size();}public boolean hasNext(){return i.hasNext();}public String next(){return i.next();}};
    }
    private NetworkInterfaceIterator interfaces()throws Exception{
        ArrayList<io.nekohasekai.libbox.NetworkInterface> values=new ArrayList<>();
        for(java.net.NetworkInterface j:Collections.list(java.net.NetworkInterface.getNetworkInterfaces())){
            if(!j.isUp()||j.isLoopback())continue;
            io.nekohasekai.libbox.NetworkInterface out=new io.nekohasekai.libbox.NetworkInterface();
            out.setName(j.getName());out.setIndex(j.getIndex());out.setMTU(j.getMTU());
            // libbox drops interfaces without IFF_UP when choosing an Android
            // outbound network. j.isUp() above has already checked this.
            int flags=android.system.OsConstants.IFF_UP | android.system.OsConstants.IFF_RUNNING;
            if(j.isPointToPoint())flags|=android.system.OsConstants.IFF_POINTOPOINT;
            if(j.supportsMulticast())flags|=android.system.OsConstants.IFF_MULTICAST;
            out.setFlags(flags);
            ArrayList<String> addr=new ArrayList<>();
            for(InterfaceAddress ip:j.getInterfaceAddresses()) addr.add(ip.getAddress().getHostAddress().split("%")[0]+"/"+ip.getNetworkPrefixLength());
            out.setAddresses(strings(addr));out.setDNSServer(strings(new ArrayList<>()));out.setGateway(strings(new ArrayList<>()));
            values.add(out);
        }
        Iterator<io.nekohasekai.libbox.NetworkInterface> i=values.iterator();
        return new NetworkInterfaceIterator(){public boolean hasNext(){return i.hasNext();}public io.nekohasekai.libbox.NetworkInterface next(){return i.next();}};
    }
    private void stopMonitor(){if(monitor!=null){try{cm().unregisterNetworkCallback(monitor);}catch(Exception ignored){}monitor=null;}}
    private void close(String result){
        try{if(engine!=null){try{engine.closeService();}finally{engine.close();}}}catch(Exception ignored){}finally{engine=null;}
        try{if(tun!=null)tun.close();}catch(Exception ignored){}finally{tun=null;}
        stopMonitor();state(result);
        if(!destroyed){stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();}
    }
    @Override public void onRevoke(){worker.execute(()->close("idle"));}
    @Override public void onDestroy(){destroyed=true;worker.execute(()->{if(engine!=null||tun!=null)close("idle");});worker.shutdown();super.onDestroy();}
}
