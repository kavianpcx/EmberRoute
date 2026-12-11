package app.emberroute;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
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
    private boolean readable=true, choosing;
    private int tab, selected, pending, chooseGeneration;
    private LinearLayout body;
    private final BroadcastReceiver changes=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){if(tab==0)draw();}
    };
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        store=new ProfileStore(this);
        try{profiles=store.load();selected=Math.min(store.selected(),Math.max(0,profiles.size()-1));}
        catch(Exception e){readable=false;}
        IntentFilter f=new IntentFilter(TunnelService.CHANGE);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(changes,f,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(changes,f);
        draw();
    }
    @Override public void onDestroy(){unregisterReceiver(changes);worker.shutdownNow();super.onDestroy();}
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
        heading("CONFIGURATION","Configs","Add or edit your own profiles. Use the + at the top to get started.");
        if(profiles.isEmpty())add(body,text("No profiles yet. Paste a link, open a JSON file, or enter server details.",16,MUTED,false),17);
        for(int i=0;i<profiles.size();i++){
            int index=i;Profile v=profiles.get(i);LinearLayout item=card();
            add(item,text(v.name+(i==selected?" · Selected":""),18,WHITE,true),0);
            add(item,text(pretty(v.type)+" · "+v.host+":"+v.port,14,MUTED,false),3);
            LinearLayout row=new LinearLayout(this);
            String[] names={"Select","Edit","Remove"};
            Runnable[] actions={()->save(new ArrayList<>(profiles),index),()->importForm(index,null),()->remove(index)};
            for(int j=0;j<names.length;j++){
                LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);p.setMargins(dp(2),0,dp(2),0);row.addView(btn(names[j],false,actions[j]),p);
            }
            add(item,row,10);add(body,item,12);
        }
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
            new String[]{"Paste link or JSON","Open configuration file","Enter server details"},
            (d,n)->{
                if(n==0)importForm(-1,null);
                if(n==1)startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),2);
                if(n==2)new AlertDialog.Builder(this).setTitle("Protocol").setItems(new String[]{"VLESS","VMess","Trojan","SSH"},
                    (e,k)->manual(new String[]{"vless","vmess","trojan","ssh"}[k])).show();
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
                if(index<0){if(next.size()>=24)throw new IllegalArgumentException("The profile limit is 24.");next.add(p);}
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
        else if(raw!=null){name.setText("Imported profile");data.setText(raw);}
        formDialog(i<0?"Add profile":"Edit profile",f,()->Profile.parse(str(name),str(data)),i);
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
