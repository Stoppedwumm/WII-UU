package wiiuu.android;

import org.json.*;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

/** Native Xbox session transport. Requires an authorized GSSV streaming token. */
final class CrossMatchaSignaling implements AutoCloseable {
    private final String origin, token;
    private String session;
    CrossMatchaSignaling(String origin, String token) {
        if (!origin.matches("https://[a-z0-9-]+\\.core\\.gssv-play-prod\\.xboxlive\\.com"))
            throw new IllegalArgumentException("Invalid streaming region");
        this.origin=origin; this.token=token;
    }
    static JSONObject obj(Object... pairs) throws JSONException {
        JSONObject o=new JSONObject();
        for(int i=0;i<pairs.length;i+=2) o.put((String)pairs[i],pairs[i+1]);
        return o;
    }
    private JSONObject request(String path,String method,JSONObject body) throws Exception {
        HttpURLConnection c=(HttpURLConnection)new URL(origin+path).openConnection();
        try {
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000); c.setReadTimeout(30000);
            c.setRequestMethod(method);
            c.setRequestProperty("Authorization","Bearer "+token);
            c.setRequestProperty("Accept","application/json");
            c.setRequestProperty("Content-Type","application/json");
            c.setRequestProperty("X-Gssv-Client","XboxComBrowser");
            c.setRequestProperty("X-MS-Device-Info",obj("appInfo",obj("env",obj("clientAppId","www.xbox.com","clientAppType","browser","clientAppVersion","21.1.98","clientSdkVersion","8.5.3","httpEnvironment","prod","sdkInstallId","")),"dev",obj("hw",obj("make","Microsoft","model","unknown","sdktype","web"),"os",obj("name","windows","ver","22631.2715","platform","desktop"),"displayInfo",obj("dimensions",obj("widthInPixels",1280,"heightInPixels",720),"pixelDensity",obj("dpiX",2,"dpiY",2)),"browser",obj("browserName","chrome","browserVersion","119.0"))).toString());
            if(body!=null){c.setDoOutput(true);try(OutputStream out=c.getOutputStream()){out.write(body.toString().getBytes(StandardCharsets.UTF_8));}}
            int status=c.getResponseCode();
            if(status==204)return obj("pending",true);
            if(status<200||status>=300)throw new IOException("Xbox HTTP "+status);
            try(InputStream in=c.getInputStream(); ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){if(out.size()+n>8000000)throw new IOException("Response too large");out.write(b,0,n);}
                String s=out.toString("UTF-8");return s.trim().isEmpty()?new JSONObject():new JSONObject(s);
            }
        }finally{c.disconnect();}
    }
    JSONObject titles()throws Exception{return request("/v2/titles","GET",null);}
    private String path(){if(session==null)throw new IllegalStateException("No session");return "/v5/sessions/cloud/"+session;}
    void start(String title)throws Exception{
        if(!title.matches("[a-zA-Z0-9._:-]{1,300}"))throw new IllegalArgumentException("Invalid title");
        close();
        JSONObject r=request("/v5/sessions/cloud/play","POST",obj("clientSessionId","","titleId",title,"systemUpdateGroup","","serverId","","fallbackRegionNames",new JSONArray(),"settings",obj("nanoVersion","V3;WebrtcTransport.dll","enableOptionalDataCollection",false,"enableTextToSpeech",false,"highContrast",0,"locale","de-DE","useIceConnection",false,"timezoneOffsetMinutes",-java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis())/60000,"sdkType","web","osName","windows")));
        String id=r.optString("sessionId");if(id.isEmpty()){String p=r.optString("sessionPath");id=p.substring(p.lastIndexOf('/')+1);}
        if(!id.matches("[A-Za-z0-9_-]{1,120}"))throw new IOException("Invalid session ID");session=id;
    }
    JSONObject state()throws Exception{return request(path()+"/state","GET",null);}
    JSONObject connect(String transferToken)throws Exception{return request(path()+"/connect","POST",obj("userToken",transferToken));}
    JSONObject offer(String sdp)throws Exception{
        JSONObject config=obj("chatConfiguration",obj("bytesPerSample",2,"expectedClipDurationMs",20,"format",obj("codec","opus","container","webm"),"numChannels",1,"sampleFrequencyHz",24000));
        String[] channels={"chat","control","input","message","reliableinput","unreliableinput"};
        int[] min={1,1,1,1,9,9},max={1,3,9,1,9,9};
        for(int i=0;i<channels.length;i++)config.put(channels[i],obj("minVersion",min[i],"maxVersion",max[i]));
        return request(path()+"/sdp","POST",obj("messageType","offer","sdp",sdp,"requestId","1","configuration",config));
    }
    JSONObject answer()throws Exception{return request(path()+"/sdp","GET",null);}
    JSONObject sendIce(JSONArray candidates)throws Exception{return request(path()+"/ice","POST",obj("iceCandidates",candidates));}
    JSONObject ice()throws Exception{return request(path()+"/ice","GET",null);}
    JSONObject keepalive()throws Exception{return request(path()+"/keepalive","POST",new JSONObject());}
    @Override public void close()throws Exception{if(session!=null){try{request(path(),"DELETE",null);}finally{session=null;}}}
}
