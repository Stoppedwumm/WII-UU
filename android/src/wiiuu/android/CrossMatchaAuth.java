package wiiuu.android;
import org.json.*;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class CrossMatchaAuth {
    private static final String CLIENT="0000000048093EE3";
    private static final String LOGIN="https://login.microsoftonline.com/consumers/oauth2/v2.0/";
    private static final String SCOPE="XboxLive.signin offline_access";
    interface Code {void show(String url,String code);}
    interface Cancel {boolean cancelled();}
    static final class Credentials {
        final String region,stream,transfer;
        Credentials(String region,String stream,String transfer){this.region=region;this.stream=stream;this.transfer=transfer;}
    }
    private static JSONObject obj(Object... p)throws JSONException{return CrossMatchaSignaling.obj(p);}
    private static JSONObject post(String url,String type,String body,boolean xbox)throws Exception{
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
        try{
            c.setInstanceFollowRedirects(false);c.setConnectTimeout(15000);c.setReadTimeout(20000);
            c.setRequestMethod("POST");c.setDoOutput(true);c.setRequestProperty("Content-Type",type);c.setRequestProperty("Accept","application/json");
            if(xbox)c.setRequestProperty("x-xbl-contract-version","1");
            try(OutputStream out=c.getOutputStream()){out.write(body.getBytes(StandardCharsets.UTF_8));}
            int status=c.getResponseCode();
            InputStream stream=status>=200&&status<300?c.getInputStream():c.getErrorStream();
            if(stream==null)throw new IOException("Authorization HTTP "+status);
            try(InputStream in=stream;ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1){if(out.size()+n>1000000)throw new IOException("Response too large");out.write(b,0,n);}
                JSONObject result=new JSONObject(out.toString("UTF-8"));
                if(status>=400&&!result.has("error"))throw new IOException("Authorization HTTP "+status);
                return result;
            }
        }finally{c.disconnect();}
    }
    private static JSONObject form(String url,String... pairs)throws Exception{
        StringBuilder b=new StringBuilder();for(int i=0;i<pairs.length;i+=2){if(i>0)b.append('&');b.append(URLEncoder.encode(pairs[i],"UTF-8")).append('=').append(URLEncoder.encode(pairs[i+1],"UTF-8"));}
        return post(url,"application/x-www-form-urlencoded",b.toString(),false);
    }
    private static JSONObject json(String url,JSONObject body)throws Exception{return post(url,"application/json",body.toString(),true);}
    private static String required(JSONObject o,String key)throws Exception{String v=o.optString(key);if(v.isEmpty())throw new IOException("Authorization missing "+key);return v;}
    static Credentials login(CrossMatchaTokenStore store,Code code,Cancel cancel)throws Exception{
        String saved=store.read();
        if(saved!=null&&!cancel.cancelled()){
            JSONObject refreshed=form(LOGIN+"token","client_id",CLIENT,"grant_type","refresh_token","refresh_token",saved,"scope",SCOPE);
            String error=refreshed.optString("error");
            if(error.isEmpty()){
                if(cancel.cancelled())throw new InterruptedException();
                String rotated=refreshed.optString("refresh_token",saved);
                store.save(rotated);
                return exchange(required(refreshed,"access_token"),rotated);
            }
            if(error.equals("invalid_grant")||error.equals("interaction_required"))store.clear();
            else throw new IOException("Microsoft refresh failed: "+error);
        }
        if(cancel.cancelled())throw new InterruptedException();
        JSONObject flow=form(LOGIN+"devicecode","client_id",CLIENT,"scope",SCOPE);
        String device=required(flow,"device_code");
        code.show(required(flow,"verification_uri"),required(flow,"user_code"));
        long end=android.os.SystemClock.elapsedRealtime()+1000L*flow.optInt("expires_in",900);
        int interval=Math.max(5,flow.optInt("interval",5));
        JSONObject oauth=null;
        while(android.os.SystemClock.elapsedRealtime()<end&&!cancel.cancelled()){
            Thread.sleep(interval*1000L);if(cancel.cancelled())throw new InterruptedException();
            JSONObject r=form(LOGIN+"token","client_id",CLIENT,"grant_type","urn:ietf:params:oauth:grant-type:device_code","device_code",device);
            String error=r.optString("error");
            if(error.equals("authorization_pending"))continue;
            if(error.equals("slow_down")){interval+=5;continue;}
            if(!error.isEmpty())throw new IOException("Microsoft device authorization rejected");
            oauth=r;break;
        }
        if(oauth==null)throw new IOException("Device authorization expired or cancelled");
        String access=required(oauth,"access_token"),refresh=required(oauth,"refresh_token");
        if(cancel.cancelled())throw new InterruptedException();
        store.save(refresh);
        return exchange(access,refresh);
    }
    private static Credentials exchange(String access,String refresh)throws Exception{
        JSONObject user=json("https://user.auth.xboxlive.com/user/authenticate",obj("Properties",obj("AuthMethod","RPS","SiteName","user.auth.xboxlive.com","RpsTicket","d="+access),"RelyingParty","http://auth.xboxlive.com","TokenType","JWT"));
        JSONObject xsts=json("https://xsts.auth.xboxlive.com/xsts/authorize",obj("Properties",obj("SandboxId","RETAIL","UserTokens",new JSONArray().put(required(user,"Token"))),"RelyingParty","http://gssv.xboxlive.com/","TokenType","JWT"));
        String x=required(xsts,"Token");
        JSONObject cloud=null;
        for(String offering:new String[]{"xgpuweb","xgpuwebf2p"}){
            try{cloud=json("https://xgpuweb.gssv-play-prod.xboxlive.com/v2/login/user",obj("token",x,"offeringId",offering));if(!cloud.optString("gsToken").isEmpty())break;}catch(IOException ignored){}
        }
        if(cloud==null)throw new IOException("Xbox streaming authorization unavailable");
        String gs=required(cloud,"gsToken");
        String region="https://weu.core.gssv-play-prod.xboxlive.com";
        JSONArray regions=cloud.optJSONArray("regions");
        if(regions!=null&&regions.length()>0){JSONObject chosen=regions.optJSONObject(0);for(int i=0;i<regions.length();i++){JSONObject r=regions.optJSONObject(i);if(r!=null&&r.optBoolean("isDefault"))chosen=r;}if(chosen!=null)region=chosen.optString("baseUri",region);}
        JSONObject grant=form("https://login.live.com/oauth20_token.srf","client_id","1f907974-e22b-4810-a9de-d9647380c97e","scope","service::http://Passport.NET/purpose::PURPOSE_XBOX_CLOUD_CONSOLE_TRANSFER_TOKEN","grant_type","refresh_token","refresh_token",refresh);
        return new Credentials(region,gs,required(grant,"access_token"));
    }
}
