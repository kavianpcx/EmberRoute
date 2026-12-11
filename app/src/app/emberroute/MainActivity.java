package app.emberroute;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.Bitmap;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.qrcode.QRCodeWriter;
import android.graphics.drawable.*;
import android.net.Uri;
import android.net.VpnService;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public final class MainActivity extends Activity {
    private static final int BLACK=0xff0a0a0a, CARD=0xff161616, EDGE=0xff343434,
        WHITE=0xfff7f7f7, MUTED=0xffb5b5b5, RED=0xffe50914, RED_TEXT=0xfffc4c52;
    private static final String VERSION="v0.1.0-alpha.1", RELEASES="https://github.com/kavianpcx/EmberRoute/releases";
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private ProfileStore store;
    private List<Profile> profiles=new ArrayList<>();
    private List<Subscription> subscriptions=new ArrayList<>();
    private final Set<String> expanded=new HashSet<>(), refreshing=new HashSet<>();
    private final Map<Profile,Long> latencies=new IdentityHashMap<>();
    private final ExecutorService pings=Executors.newFixedThreadPool(6);
    private boolean readable=true, choosing, sortPing, measuring;
    private int tab, selected, pending, chooseGeneration;
    private LinearLayout body;
    private final BroadcastReceiver changes=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){if(tab==0)draw();}
    };
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        store=new ProfileStore(this);
        try{profiles=store.load();subscriptions=store.subscriptions();selected=Math.min(store.selected(),Math.max(0,profiles.size()-1));}
        catch(Exception e){readable=false;}
        IntentFilter f=new IntentFilter(TunnelService.CHANGE);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(changes,f,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(changes,f);
        draw();
    }
    @Override public void onDestroy(){unregisterReceiver(changes);worker.shutdownNow();pings.shutdownNow();super.onDestroy();}
    private int dp(int px){return Math.round(px*getResources().getDisplayMetrics().density);}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(1);return l;}
    private GradientDrawable shape(int color,int border,int rad){
        GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(rad));if(border!=0)g.setStroke(dp(1),border);return g;
    }
    private void add(LinearLayout l,View v,int top){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(top);l.addView(v,p);
    }
    private TextView text(String value,int sp,int color,boolean bold){
        TextView t=new TextView(this);t.setText(value);t.setTextSize(sp);t.setTextColor(color);t.setLineSpacing(dp(2),1.08f);
        if(bold)t.setTypeface(Typeface.create("sans-serif-medium",0));return t;
    }
    private Button btn(String text,boolean red,Runnable f){
        Button b=new Button(this);b.setText(text);b.setAllCaps(false);b.setTextSize(15);b.setTextColor(WHITE);b.setMinHeight(dp(50));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33ffffff),shape(red?RED:CARD,red?0:EDGE,16),null));
        b.setOnClickListener(v->f.run());return b;
    }
    private void draw(){
        LinearLayout root=column();root.setBackgroundColor(BLACK);root.setPadding(dp(18),dp(10),dp(18),dp(12));root.setFitsSystemWindows(true);setContentView(root);
        LinearLayout top=new LinearLayout(this);top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark=new ImageView(this);mark.setImageResource(R.drawable.ember);top.addView(mark,new LinearLayout.LayoutParams(dp(42),dp(42)));
        LinearLayout word=column();
        add(word,text("EmberRoute",22,WHITE,true),0);
        TextView caption=text("PERSONAL TUNNEL",10,MUTED,true);caption.setLetterSpacing(.15f);add(word,caption,1);
        top.addView(word,new LinearLayout.LayoutParams(0,-2,1));
        ImageButton plus=iconButton(R.drawable.ic_add,"Add a profile",this::addChoice, CARD, EDGE, WHITE);
        if(tab==1&&readable){
            ImageButton qr=iconButton(R.drawable.ic_scan,"Scan configuration QR code",this::scanQr,CARD,EDGE,WHITE);
            LinearLayout.LayoutParams qp=new LinearLayout.LayoutParams(dp(48),dp(48));qp.rightMargin=dp(7);top.addView(qr,qp);
        }
        top.addView(plus,new LinearLayout.LayoutParams(dp(48),dp(48)));add(root,top,0);
        ScrollView scroll=new ScrollView(this);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));body=column();
        body.setPadding(0,0,0,dp(22));scroll.addView(body);
        LinearLayout nav=new LinearLayout(this);nav.setBackground(shape(CARD,EDGE,20));
        String[] items={"Home","Configs","Settings"};
        int[] icons={R.drawable.ic_home,R.drawable.ic_config,R.drawable.ic_settings};
        for(int i=0;i<items.length;i++){
            int next=i;Button b=btn(items[i],false,()->{tab=next;draw();});b.setSelected(tab==i);
            b.setTextSize(13);b.setPadding(dp(4),dp(6),dp(4),dp(5));
            b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x24ffffff),shape(tab==i?0xff2a1112:CARD,0,14),null));
            android.graphics.drawable.Drawable icon=getDrawable(icons[i]).mutate();
            icon.setTint(tab==i?RED_TEXT:MUTED);icon.setBounds(0,0,dp(22),dp(22));
            b.setCompoundDrawables(null,icon,null,null);b.setCompoundDrawablePadding(dp(3));
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);p.setMargins(dp(4),dp(4),dp(4),dp(4));nav.addView(b,p);
        }
        add(root,nav,6);
        if(!readable){add(body,text("Your saved profiles could not be unlocked. Nothing was overwritten.",16,RED,true),18);return;}
        if(tab==0)home();else if(tab==1)list();else settings();
    }
    private void heading(String kicker,String title,String desc){
        TextView tag=text(kicker,12,RED,true);tag.setLetterSpacing(0.13f);add(body,tag,29);
        add(body,text(title,35,WHITE,true),6);add(body,text(desc,16,MUTED,false),5);
    }
    private boolean busy(){return "ready".equals(TunnelService.state)||"connecting".equals(TunnelService.state);}
    private ImageButton iconButton(int resource,String desc,Runnable action,int bg,int outline,int color){
        ImageButton b=new ImageButton(this);
        b.setImageResource(resource);b.setImageTintList(ColorStateList.valueOf(color));
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);b.setPadding(dp(11),dp(11),dp(11),dp(11));
        b.setContentDescription(desc);b.setTooltipText(desc);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x30ffffff),shape(bg,outline,16),null));
        b.setOnClickListener(v->action.run());return b;
    }
    private void centered(LinearLayout in,View v,int width,int height,int top,int bottom){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(width<0?width:dp(width),height<0?height:dp(height));
        p.gravity=Gravity.CENTER_HORIZONTAL;p.setMargins(0,dp(top),0,dp(bottom));in.addView(v,p);
    }
    private void home(){
        String s=TunnelService.state;
        boolean connecting=s.equals("connecting")||choosing, ready=s.equals("ready");
        String title=ready?"Tunnel ready":connecting?"Connecting…":s.equals("error")?"Could not start":"Not connected";
        String desc=ready?"Android has opened the tunnel.":connecting?"Setting up the selected connection.":s.equals("error")?"Check your configuration and try again.":"Choose a config, then tap the power button.";
        TextView kicker=text("CONNECTION",11,MUTED,true);kicker.setLetterSpacing(.2f);kicker.setGravity(Gravity.CENTER);
        centered(body,kicker,-1,-2,30,0);
        FrameLayout ring=new FrameLayout(this);
        ring.setBackground(circle(0xff171717,connecting||ready?RED:0xff4a4a4a,2));
        String action=connecting?"Cancel connection":ready?"Disconnect":profiles.isEmpty()?"Add a profile":"Connect";
        ImageButton power=iconButton(R.drawable.ic_power,action,()->{
            if(choosing){choosing=false;chooseGeneration++;draw();return;}
            if(busy()){startService(new Intent(this,TunnelService.class).setAction(TunnelService.STOP));return;}
            if(profiles.isEmpty()){addChoice();return;}
            connect();
        },0xff111111,0,ready||connecting?WHITE:RED_TEXT);
        power.setBackground(new RippleDrawable(ColorStateList.valueOf(0x30ffffff),circle(ready?RED:0xff111111,0,0),null));
        power.setPadding(dp(29),dp(29),dp(29),dp(29));
        FrameLayout.LayoutParams button=new FrameLayout.LayoutParams(dp(113),dp(113),Gravity.CENTER);ring.addView(power,button);
        if(connecting){
            ProgressBar spin=new ProgressBar(this,null,android.R.attr.progressBarStyleLarge);
            spin.setIndeterminate(true);spin.setIndeterminateTintList(ColorStateList.valueOf(RED_TEXT));
            spin.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            ring.addView(spin,new FrameLayout.LayoutParams(dp(144),dp(144),Gravity.CENTER));
        }
        centered(body,ring,165,165,17,17);
        LinearLayout state=card();
        TextView status=text(title,28,WHITE,true);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(state,status,0);add(state,text(desc,14,MUTED,false),3);
        add(body,state,0);
        LinearLayout card=card();
        TextView tag=text("ACTIVE CONFIG",11,RED_TEXT,true);tag.setLetterSpacing(.14f);add(card,tag,0);
        if(!profiles.isEmpty()){
            Profile profile=profiles.get(selected);
            add(card,text(profile.name,20,WHITE,true),4);
            add(card,text(pretty(profile.type)+" · "+profile.host+":"+profile.port,14,MUTED,false),3);
            add(card,btn("Test TCP latency",false,()->latency(profile)),12);
        }else{
            add(card,text("No config selected",17,WHITE,true),5);
            add(card,text("Use the + at the top to add a config.",14,MUTED,false),4);
        }
        add(body,card,11);
    }
    private GradientDrawable circle(int color,int border,int stroke){
        GradientDrawable g=new GradientDrawable();g.setShape(GradientDrawable.OVAL);g.setColor(color);
        if(stroke!=0)g.setStroke(dp(stroke),border);return g;
    }
    private LinearLayout card(){
        LinearLayout item=column();item.setPadding(dp(15),dp(12),dp(15),dp(15));item.setBackground(shape(CARD,EDGE,18));return item;
    }
    private void list(){
        heading("CONFIGURATION","Configs","Import a link, scan a QR code, or add a subscription.");
        LinearLayout tools=new LinearLayout(this);
        Button order=btn(sortPing?"Sort: TCP ping":"Sort: Name",false,()->{sortPing=!sortPing;draw();});
        Button ping=btn(measuring?"Testing…":"Ping all",false,this::pingAll);
        ping.setEnabled(!measuring&&!profiles.isEmpty());
        tools.addView(order,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout.LayoutParams edge=new LinearLayout.LayoutParams(0,-2,1);edge.leftMargin=dp(8);tools.addView(ping,edge);
        add(body,tools,13);
        if(profiles.isEmpty()&&subscriptions.isEmpty())
            add(body,text("No configs yet. Use + or Scan QR to add one.",16,MUTED,false),17);
        for(Subscription sub:subscriptions){
            List<Integer> members=members(sub.id);
            LinearLayout box=card(),top=new LinearLayout(this);top.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout copy=column();
            add(copy,text(sub.name,18,WHITE,true),0);
            add(copy,text(members.size()+" config"+(members.size()==1?"":"s")+(refreshing.contains(sub.id)?" · Refreshing…":""),13,MUTED,false),2);
            top.addView(copy,new LinearLayout.LayoutParams(0,-2,1));
            ImageButton refresh=iconButton(R.drawable.ic_refresh,"Refresh "+sub.name,()->fetchSubscription(sub),CARD,0,RED_TEXT);
            refresh.setEnabled(!refreshing.contains(sub.id));top.addView(refresh,new LinearLayout.LayoutParams(dp(46),dp(46)));
            ImageButton more=iconButton(R.drawable.ic_more,"Options for "+sub.name,()->subMenu(sub),CARD,0,MUTED);
            top.addView(more,new LinearLayout.LayoutParams(dp(46),dp(46)));add(box,top,0);
            add(box,btn(expanded.contains(sub.id)?"Hide configs":"Show configs",false,()->{
                if(!expanded.add(sub.id))expanded.remove(sub.id);draw();
            }),8);
            if(expanded.contains(sub.id))for(int index:members)profileRow(box,index);
            add(body,box,12);
        }
        for(int index:members(""))profileRow(body,index);
    }
    private List<Integer> members(String group){
        List<Integer> rows=new ArrayList<>();
        for(int i=0;i<profiles.size();i++)if(group.equals(profiles.get(i).group))rows.add(i);
        Comparator<Integer> byName=Comparator.comparing(i->profiles.get(i).name,String.CASE_INSENSITIVE_ORDER);
        if(sortPing)rows.sort(Comparator.<Integer>comparingLong(i->{long p=latencies.getOrDefault(profiles.get(i),-1L);return p<0?Long.MAX_VALUE:p;}).thenComparing(byName));
        else rows.sort(byName);
        return rows;
    }
    private void profileRow(LinearLayout container,int index){
        Profile v=profiles.get(index);LinearLayout item=card(), row=new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);LinearLayout label=column();
        add(label,text(v.name+(index==selected?" · Selected":""),17,WHITE,true),0);
        Long ping=latencies.get(v);
        add(label,text(pretty(v.type)+" · "+v.host+":"+v.port+(ping==null?"":ping<0?" · Unreachable":" · "+ping+" ms"),13,MUTED,false),3);
        label.setContentDescription("Select "+v.name);label.setFocusable(true);
        label.setOnClickListener(x->save(new ArrayList<>(profiles),index));
        row.addView(label,new LinearLayout.LayoutParams(0,-2,1));
        row.addView(iconButton(R.drawable.ic_more,"Options for "+v.name,()->profileMenu(index),CARD,0,MUTED),new LinearLayout.LayoutParams(dp(46),dp(46)));
        add(item,row,0);add(container,item,9);
    }
    private void profileMenu(int index){
        Profile p=profiles.get(index);
        new AlertDialog.Builder(this).setTitle(p.name).setItems(
            p.group.isEmpty()?new String[]{"Select","Test TCP latency","Share config","Edit","Remove"}:
                new String[]{"Select","Test TCP latency","Share config"},(d,n)->{
                    if(n==0)save(new ArrayList<>(profiles),index);
                    if(n==1)latency(p);
                    if(n==2)shareProfile(p);
                    if(n==3)importForm(index,null);
                    if(n==4)remove(index);
                }).setNegativeButton("Cancel",null).show();
    }
    private void scanQr(){
        if(busy()){msg("Disconnect before importing a profile.");return;}
        startActivityForResult(new Intent(this,QrScanActivity.class),3);
    }
    private void shareProfile(Profile profile){
        try{shareSecret(profile.shareLink(),"Config link");}
        catch(Exception e){msg("This profile could not be exported.");}
    }
    private void shareSecret(String value,String label){
        new AlertDialog.Builder(this).setTitle("Share private credentials?")
            .setMessage("Anyone with this link or QR code may be able to use your server. Only share it with someone you trust.")
            .setNegativeButton("Cancel",null).setPositiveButton("Continue",(d,n)->new AlertDialog.Builder(this).setTitle(label)
                .setItems(new String[]{"Copy link","Show QR code","Share link"},(x,which)->{
                    if(which==0){
                        ClipboardManager clipboard=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
                        ClipData clip=ClipData.newPlainText(label,value);
                        PersistableBundle extras=new PersistableBundle();extras.putBoolean("android.content.extra.IS_SENSITIVE",true);
                        clip.getDescription().setExtras(extras);clipboard.setPrimaryClip(clip);msg("Link copied. Keep it private.");
                    }else if(which==1)showQr(value);
                    else startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,value),"Share private link"));
                }).setNegativeButton("Cancel",null).show()).show();
    }
    private void showQr(String value){
        try{
            int size=420;com.google.zxing.common.BitMatrix m=new QRCodeWriter().encode(value,BarcodeFormat.QR_CODE,size,size);
            Bitmap bitmap=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);
            int[] pixels=new int[size*size];
            for(int y=0;y<size;y++)for(int x=0;x<size;x++)pixels[y*size+x]=m.get(x,y)?0xff000000:0xffffffff;
            bitmap.setPixels(pixels,0,size,0,0,size,size);
            ImageView image=new ImageView(this);image.setContentDescription("Private config QR code");image.setImageBitmap(bitmap);image.setAdjustViewBounds(true);
            LinearLayout panel=form();add(panel,image,10);add(panel,text("This code contains private credentials.",14,MUTED,false),8);
            AlertDialog dialog=new AlertDialog.Builder(this).setTitle("QR code").setView(panel).setPositiveButton("Done",null).create();
            if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            dialog.show();
        }catch(Exception e){msg("This config is too large for a QR code. Copy the link instead.");}
    }
    private void pingAll(){
        if(busy()||choosing){msg("Disconnect before measuring endpoint latency.");return;}
        if(measuring||profiles.isEmpty())return;
        measuring=true;draw();
        List<Profile> snapshot=new ArrayList<>(profiles);
        List<CompletableFuture<Void>> requests=new ArrayList<>();
        Map<Profile,Long> values=new ConcurrentHashMap<>();
        for(Profile profile:snapshot)if(tcp(profile))requests.add(CompletableFuture.runAsync(()->values.put(profile,reach(profile)),pings));
        CompletableFuture.allOf(requests.toArray(new CompletableFuture<?>[0])).whenComplete((ok,error)->runOnUiThread(()->{
            if(isDestroyed())return; measuring=false;latencies.clear();latencies.putAll(values);
            if(tab==1)draw();msg("TCP endpoint reachability measured; UDP-only profiles skipped.");
        }));
    }
    private void subscriptionForm(String scanned){
        if(busy()){msg("Disconnect before changing a subscription.");return;}
        if(subscriptions.size()>=Subscription.MAX_GROUPS){msg("The subscription limit is 12.");return;}
        LinearLayout f=form();EditText name=field(f,"Subscription name",false),url=field(f,"HTTPS subscription URL",false);
        if(scanned!=null){name.setText("Imported subscription");url.setText(scanned);}
        add(f,text("Only open URLs you trust. Refresh requests the list from its provider; it never connects to a tunnel.",13,MUTED,false),8);
        TextView error=text("",13,RED_TEXT,true);add(f,error,4);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Add subscription").setView(f)
            .setPositiveButton("Fetch list",null).setNegativeButton("Cancel",null).create();
        dialog.setOnShowListener(v->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(x->{
            try{Subscription entry=Subscription.create(str(name),str(url));dialog.dismiss();fetchSubscription(entry);}
            catch(Exception e){error.setText("Enter a name and a valid HTTPS subscription URL.");}
        }));
        if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
    }
    private void subMenu(Subscription sub){
        new AlertDialog.Builder(this).setTitle(sub.name).setItems(new String[]{"Refresh","Share subscription link","Remove subscription"},(d,n)->{
            if(n==0)fetchSubscription(sub);
            if(n==1)shareSecret(sub.url,"Subscription link");
            if(n==2&&!busy()&&!refreshing.contains(sub.id))new AlertDialog.Builder(this).setTitle("Remove this subscription?")
                .setMessage("This also removes its imported configs. Other configs stay on this device.").setNegativeButton("Cancel",null)
                .setPositiveButton("Remove",(a,b)->{
                    List<Subscription> next=new ArrayList<>(subscriptions);next.remove(sub);
                    List<Profile> remaining=new ArrayList<>(profiles);remaining.removeIf(v->sub.id.equals(v.group));
                    saveSubscription(remaining,next,null);
                }).show();
        }).setNegativeButton("Cancel",null).show();
    }
    private void fetchSubscription(Subscription sub){
        if(busy()||choosing){msg("Disconnect before refreshing a subscription.");return;}
        if(!refreshing.add(sub.id))return;
        boolean existing=subscriptions.contains(sub);
        tab=1;draw();msg("Fetching subscription…");
        worker.execute(()->{
            try{
                List<Profile> rows=sub.fetch();Subscription updated=sub.refreshed();
                runOnUiThread(()->{
                    if(isDestroyed())return;refreshing.remove(sub.id);
                    if(busy()||choosing||existing&&!subscriptions.contains(sub)){if(tab==1)draw();return;}
                    if(!existing&&subscriptions.size()>=Subscription.MAX_GROUPS){msg("The subscription limit is 12.");return;}
                    List<Profile> next=new ArrayList<>(profiles);next.removeIf(v->sub.id.equals(v.group));
                    if(next.size()+rows.size()>Subscription.MAX_PROFILES){msg("The device profile limit is 96.");if(tab==1)draw();return;}
                    next.addAll(rows);List<Subscription> subs=new ArrayList<>(subscriptions);
                    if(existing)subs.set(subs.indexOf(sub),updated);else subs.add(updated);
                    saveSubscription(next,subs,sub.id);
                });
            }catch(Exception e){runOnUiThread(()->{
                if(isDestroyed())return;refreshing.remove(sub.id);if(tab==1)draw();
                msg("Could not import a supported HTTPS subscription. Existing configs were kept.");
            });}
        });
    }
    private void saveSubscription(List<Profile> next,List<Subscription> subs,String open){
        Profile active=profiles.isEmpty()?null:profiles.get(selected);
        int target=0;
        if(active!=null)for(int i=0;i<next.size();i++){
            Profile row=next.get(i);
            if(row==active||row.group.equals(active.group)&&row.node.toString().equals(active.node.toString())){target=i;break;}
        }
        try{
            store.save(next,target,subs);profiles=next;subscriptions=subs;selected=target;
            if(open!=null)expanded.add(open);if(tab==1)draw();
        }catch(Exception e){msg("Could not save subscription changes. Existing configs were kept.");}
    }
    private void settings(){
        heading("PREFERENCES","Settings","No account. Profiles stay on this device.");
        Switch smart=new Switch(this);smart.setText("Smart Switch");smart.setTextColor(WHITE);smart.setTextSize(17);smart.setMinHeight(dp(50));smart.setChecked(store.smart());
        smart.setOnCheckedChangeListener((v,on)->store.smart(on));add(body,smart,14);
        add(body,text("If the selected TCP endpoint fails before connection, EmberRoute can ask to use another saved profile. No direct or UDP fallback.",14,MUTED,false),3);
        add(body,btn("Check for updates",false,this::update),18);
        add(body,text(VERSION+" · Open source",14,MUTED,false),14);
    }
    private void addChoice(){
        if(busy()){msg("Disconnect before changing a profile.");return;}
        new AlertDialog.Builder(this).setTitle("Add a profile").setItems(
            new String[]{"Paste link or JSON","Open configuration file","Enter server details","Scan QR code","Add HTTPS subscription"},
            (d,n)->{
                if(n==0)importForm(-1,null);
                if(n==1)startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),2);
                if(n==2)new AlertDialog.Builder(this).setTitle("Protocol").setItems(new String[]{"VLESS","VMess","Trojan","SSH"},
                    (e,k)->manual(new String[]{"vless","vmess","trojan","ssh"}[k])).show();
                if(n==3)scanQr();
                if(n==4)subscriptionForm(null);
            }).setNegativeButton("Cancel",null).show();
    }
    private static String pretty(String t){
      switch(t){case "vless":return "VLESS";case "vmess":return "VMess";case "ssh":return "SSH";case "openvpn-client":return "OpenVPN";case "trojan":return "Trojan";default:return "Shadowsocks";}
    }
    private EditText field(LinearLayout l,String prompt,boolean multi){
        TextView title=text(prompt,14,WHITE,true);add(l,title,9);
        EditText e=new EditText(this);e.setId(View.generateViewId());title.setLabelFor(e.getId());
        e.setTextColor(WHITE);e.setSaveEnabled(false);e.setTextSize(16);e.setMinHeight(dp(48));e.setSingleLine(!multi);
        e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS|(multi?InputType.TYPE_TEXT_FLAG_MULTI_LINE:0));
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        e.setMaxLines(multi?8:1);e.setPadding(dp(12),dp(8),dp(12),dp(8));e.setBackground(shape(CARD,EDGE,12));add(l,e,3);return e;
    }
    private LinearLayout form(){LinearLayout l=column();l.setPadding(dp(18),dp(4),dp(18),dp(8));return l;}
    private interface Factory {Profile get()throws Exception;}
    private void formDialog(String title,LinearLayout f,Factory factory,int index){
        ScrollView scroll=new ScrollView(this);scroll.addView(f);
        TextView error=text("",14,RED,true);error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);add(f,error,8);
        AlertDialog d=new AlertDialog.Builder(this).setTitle(title).setView(scroll).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();
        d.setOnShowListener(v->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b->{
            try{
                if(busy()){error.setText("Disconnect before changing a profile.");return;}
                Profile p=factory.get();List<Profile> next=new ArrayList<>(profiles);
                if(index<0){if(next.size()>=Subscription.MAX_PROFILES)throw new IllegalArgumentException("The device profile limit is 96.");next.add(p);}
                else next.set(index,p);
                store.save(next,index<0?next.size()-1:selected);
                profiles=next;if(index<0)selected=next.size()-1;d.dismiss();tab=1;draw();
            }catch(IllegalArgumentException ex){error.setText(ex instanceof NumberFormatException?"Enter a valid server port.":ex.getMessage());}
            catch(Exception ex){error.setText("Could not save this profile. Check the format and required fields.");}
        }));d.show();if(d.getWindow()!=null)d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    private void importForm(int i,String raw){
        if(busy()){msg("Disconnect before editing a profile.");return;}
        LinearLayout f=form();EditText name=field(f,"Profile name",false),data=field(f,"Share link, JSON or inline OpenVPN profile",true);
        if(i>=0){name.setText(profiles.get(i).name);data.setText(profiles.get(i).node.toString());}
        else if(raw!=null){data.setText(raw);}
        formDialog(i<0?"Add profile":"Edit profile",f,()->Profile.importConfig(str(name),str(data)),i);
    }
    private static String str(EditText e){return e.getText().toString();}
    private void manual(String type){
        LinearLayout f=form();EditText n=field(f,"Profile name",false),h=field(f,"Server address",false),p=field(f,"Port",false);
        p.setInputType(InputType.TYPE_CLASS_NUMBER);p.setText(type.equals("ssh")?"22":"443");
        EditText u=type.equals("ssh")?field(f,"SSH username",false):null;
        EditText s=field(f,type.equals("ssh")?"Password or private key":type.equals("trojan")?"Password":"UUID",type.equals("ssh"));
        s.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());
        EditText k=field(f,type.equals("ssh")?"Trusted server public host key":"TLS server name (optional for VLESS / VMess)",type.equals("ssh"));
        formDialog("Add "+pretty(type),f,()->Profile.manual(str(n),type,str(h),str(p),u==null?"":str(u),str(s),str(k)),-1);
    }
    private void save(List<Profile> next,int index){
        if(busy()){msg("Disconnect before changing a profile.");return;}
        try{store.save(next,index);profiles=next;selected=index;draw();}catch(Exception e){msg("Could not save the change.");}
    }
    private void remove(int i){
        if(busy()){msg("Disconnect before removing a profile.");return;}
        new AlertDialog.Builder(this).setTitle("Remove this profile?").setMessage(profiles.get(i).name).setNegativeButton("Cancel",null)
           .setPositiveButton("Remove",(d,n)->{List<Profile> next=new ArrayList<>(profiles);next.remove(i);
               save(next,selected>i?selected-1:Math.min(selected,Math.max(0,next.size()-1)));}).show();
    }
    private void connect(){
        if(choosing)return;pending=selected;
        Intent p=VpnService.prepare(this);if(p!=null)startActivityForResult(p,1);else choose();
    }
    private boolean tcp(Profile p){return !p.type.equals("openvpn-client")||"tcp".equals(p.node.optString("network"));}
    private long reach(Profile p){
        long at=SystemClock.elapsedRealtime();
        try(Socket s=new Socket()){s.connect(new InetSocketAddress(p.host,p.port),1500);return SystemClock.elapsedRealtime()-at;}
        catch(Exception e){return -1;}
    }
    private void choose(){
        if(pending<0||pending>=profiles.size())return;
        int p=pending;
        if(!store.smart()||!tcp(profiles.get(p))){launch(p);return;}
        choosing=true;int generation=++chooseGeneration;draw();List<Profile> snapshot=new ArrayList<>(profiles);
        worker.execute(()->{
            int found=p;
            if(reach(snapshot.get(p))<0)for(int i=0;i<snapshot.size();i++)if(i!=p&&tcp(snapshot.get(i))&&reach(snapshot.get(i))>=0){found=i;break;}
            Profile candidate=snapshot.get(found);boolean replacement=found!=p;
            runOnUiThread(()->{
                if(generation!=chooseGeneration||isDestroyed())return;choosing=false;if(busy()||!profiles.contains(candidate))return;draw();
                if(replacement)new AlertDialog.Builder(this).setTitle("Use a reachable profile?").setMessage("The selected TCP endpoint did not respond. Try "+candidate.name+"?")
                    .setNegativeButton("Cancel",null).setPositiveButton("Connect",(a,b)->{
                        int index=profiles.indexOf(candidate);if(index>=0&&!busy()){save(new ArrayList<>(profiles),index);launch(index);}
                    }).show();
                else launch(profiles.indexOf(candidate));
            });
        });
    }
    private void launch(int index){
        if(busy()||index<0)return;TunnelService.state="connecting";tab=0;draw();
        try{startForegroundService(new Intent(this,TunnelService.class).setAction(TunnelService.START).putExtra("profile",index));}
        catch(Exception e){TunnelService.state="error";draw();}
    }
    private void latency(Profile p){
        if(!tcp(p)){msg("This UDP profile cannot be measured with TCP.");return;}
        if(busy()){msg("Disconnect before measuring direct endpoint latency.");return;}
        msg("Testing TCP reachability…");
        worker.execute(()->{long ms=reach(p);runOnUiThread(()->{if(!isDestroyed())new AlertDialog.Builder(this).setTitle("TCP latency")
           .setMessage(ms<0?"The server and port did not respond.":ms+" ms. This measures endpoint reachability, not VPN authentication.")
           .setPositiveButton("OK",null).show();});});
    }
    private void update(){
        msg("Checking GitHub…");
        worker.execute(()->{
            String result;boolean available=false;HttpURLConnection c=null;
            try{
                c=(HttpURLConnection)new URL("https://api.github.com/repos/kavianpcx/EmberRoute/releases?per_page=20").openConnection();
                c.setInstanceFollowRedirects(false);c.setConnectTimeout(5000);c.setReadTimeout(5000);c.setRequestProperty("User-Agent","EmberRoute/"+VERSION);
                try(InputStream in=c.getInputStream()){
                    JSONArray a=new JSONArray(read(in));
                    for(int i=0;i<a.length();i++){JSONObject r=a.getJSONObject(i);
                        if(!r.optBoolean("draft")&&Version.newer(r.optString("tag_name"),VERSION)){available=true;break;}}
                    result=available?"A newer version is available. Nothing will install automatically.":"No newer release found.";
                }
            }catch(Exception e){result="Could not check for updates. Try again later.";}finally{if(c!=null)c.disconnect();}
            String content=result;boolean open=available;
            runOnUiThread(()->{if(!isDestroyed()){
                AlertDialog.Builder b=new AlertDialog.Builder(this).setTitle("Updates").setMessage(content).setPositiveButton("Close",null);
                if(open)b.setNeutralButton("Open releases",(d,n)->startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(RELEASES))));b.show();
            }});
        });
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==1){if(result==RESULT_OK)choose();else msg("Android permission wasn’t granted.");}
        if(request==3&&result==RESULT_OK&&data!=null){
            String value=data.getStringExtra("value");
            if(value!=null){
                value=value.trim();
                if(value.startsWith("https://"))subscriptionForm(value);
                else importForm(-1,value);
            }
        }
        if(request==2&&result==RESULT_OK&&data!=null&&data.getData()!=null){
            try(InputStream in=getContentResolver().openInputStream(data.getData())){importForm(-1,read(in));}
            catch(Exception e){msg("Pick a text profile under 512 KB.");}
        }
    }
    static String read(InputStream in)throws Exception{
        if(in==null)throw new IOException();
        ByteArrayOutputStream b=new ByteArrayOutputStream();byte[] part=new byte[4096];int read;
        while((read=in.read(part))!=-1){if(b.size()+read>Profile.LIMIT)throw new IOException();b.write(part,0,read);}
        return new String(b.toByteArray(),StandardCharsets.UTF_8);
    }
    private void msg(String text){Toast.makeText(this,text,Toast.LENGTH_SHORT).show();}
}
