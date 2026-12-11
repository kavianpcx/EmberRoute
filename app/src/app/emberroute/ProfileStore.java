package app.emberroute;
import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.security.KeyStore;
import java.security.Key;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.json.JSONArray;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.spec.GCMParameterSpec;
import java.util.ArrayList;
import java.util.List;

final class ProfileStore {
    private final SharedPreferences prefs;
    private static final String ALIAS="emberroute-profiles-v1";
    ProfileStore(Context c) {prefs=c.getSharedPreferences("ember",0);}
    private static synchronized Key key() throws Exception {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
        Key k=ks.getKey(ALIAS,null);
        if(k!=null)return k;
        KeyGenerator g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }
    private JSONArray decrypt(String keyName)throws Exception{
        String v=prefs.getString(keyName,null);if(v==null)return new JSONArray();
        String[] parts=v.split(":",2);
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.getDecoder().decode(parts[0])));
        return new JSONArray(new String(c.doFinal(Base64.getDecoder().decode(parts[1])),StandardCharsets.UTF_8));
    }
    private String encrypt(JSONArray a)throws Exception{
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key());
        Base64.Encoder e=Base64.getEncoder();
        return e.encodeToString(c.getIV())+":"+e.encodeToString(c.doFinal(a.toString().getBytes(StandardCharsets.UTF_8)));
    }
    List<Profile> load() throws Exception {
        List<Profile> profiles=new ArrayList<>();
        JSONArray a=decrypt("profiles");
        for(int i=0;i<a.length();i++)profiles.add(Profile.saved(a.getString(i)));
        return profiles;
    }
    List<Subscription> subscriptions()throws Exception{
        List<Subscription> entries=new ArrayList<>();
        JSONArray a=decrypt("subscriptions");
        for(int i=0;i<a.length();i++)entries.add(Subscription.from(a.getJSONObject(i)));
        return entries;
    }
    void save(List<Profile> list,int selected)throws Exception{save(list,selected,null);}
    void save(List<Profile> list,int selected,List<Subscription> subs)throws Exception{
        JSONArray a=new JSONArray();for(Profile p:list)a.put(p.stored());
        SharedPreferences.Editor edit=prefs.edit().putString("profiles",encrypt(a)).putInt("selected",selected);
        if(subs!=null){
            JSONArray b=new JSONArray();for(Subscription s:subs)b.put(s.json());
            edit.putString("subscriptions",encrypt(b));
        }
        if(!edit.commit())throw new IllegalStateException("Profile storage unavailable.");
    }
    int selected(){return prefs.getInt("selected",0);}
    boolean smart(){return prefs.getBoolean("smart",false);}
    void smart(boolean on){prefs.edit().putBoolean("smart",on).apply();}
}
