package wiiuu.android;
import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.security.KeyStore;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import java.nio.charset.StandardCharsets;

final class CrossMatchaTokenStore {
    private static final String ALIAS="wiiuu.crossmatcha.refresh.v1";
    private final SharedPreferences prefs;
    CrossMatchaTokenStore(Context context){prefs=context.getSharedPreferences("crossmatcha_auth",Context.MODE_PRIVATE);}
    private KeyStore store()throws Exception{KeyStore s=KeyStore.getInstance("AndroidKeyStore");s.load(null);return s;}
    private SecretKey key()throws Exception{
        KeyStore s=store();if(s.containsAlias(ALIAS))return (SecretKey)s.getKey(ALIAS,null);
        KeyGenerator g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());return g.generateKey();
    }
    synchronized String read(){
        String value=prefs.getString("refresh",null);if(value==null)return null;
        try{String[] p=value.split(":",2);Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.decode(p[0],Base64.NO_WRAP)));return new String(c.doFinal(Base64.decode(p[1],Base64.NO_WRAP)),StandardCharsets.UTF_8);}
        catch(Exception e){clear();return null;}
    }
    synchronized void save(String token)throws Exception{
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key());
        String value=Base64.encodeToString(c.getIV(),Base64.NO_WRAP)+":"+Base64.encodeToString(c.doFinal(token.getBytes(StandardCharsets.UTF_8)),Base64.NO_WRAP);
        if(!prefs.edit().putString("refresh",value).commit())throw new java.io.IOException("Unable to save login");
    }
    synchronized void clear(){prefs.edit().remove("refresh").commit();try{store().deleteEntry(ALIAS);}catch(Exception ignored){}}
}
