package wiiuu.android;
import android.content.Context;
import org.webrtc.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;

final class CrossMatchaRtc implements AutoCloseable {
    private final CrossMatchaSignaling api;
    private final CrossMatchaInput input;
    private final SurfaceViewRenderer renderer;
    private final EglBase egl;
    private final PeerConnectionFactory factory;
    private final PeerConnection peer;
    private final Map<String,DataChannel> channels=new HashMap<>();
    private final ConcurrentLinkedQueue<JSONObject> ice=new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<String> messages=new ConcurrentLinkedQueue<>();
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService maintenance=Executors.newSingleThreadScheduledExecutor();
    private volatile boolean closed, gathering, connected;
    private VideoTrack video;
    interface Status { void update(String message); }
    CrossMatchaRtc(Context context,SurfaceViewRenderer renderer,CrossMatchaSignaling api,CrossMatchaInput input){
        this.api=api;this.input=input;this.renderer=renderer;
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context.getApplicationContext()).createInitializationOptions());
        egl=EglBase.create();renderer.init(egl.getEglBaseContext(),null);
        factory=PeerConnectionFactory.builder().setVideoDecoderFactory(new DefaultVideoDecoderFactory(egl.getEglBaseContext())).setVideoEncoderFactory(new DefaultVideoEncoderFactory(egl.getEglBaseContext(),true,true)).createPeerConnectionFactory();
        PeerConnection.RTCConfiguration config=new PeerConnection.RTCConfiguration(Collections.emptyList());
        config.sdpSemantics=PeerConnection.SdpSemantics.UNIFIED_PLAN;
        peer=factory.createPeerConnection(config,new PeerConnection.Observer(){
            public void onSignalingChange(PeerConnection.SignalingState s){}
            public void onIceConnectionChange(PeerConnection.IceConnectionState s){connected=s==PeerConnection.IceConnectionState.CONNECTED||s==PeerConnection.IceConnectionState.COMPLETED;}
            public void onIceConnectionReceivingChange(boolean b){}
            public void onIceGatheringChange(PeerConnection.IceGatheringState s){gathering=s==PeerConnection.IceGatheringState.COMPLETE;}
            public void onIceCandidate(IceCandidate c){try{ice.add(CrossMatchaSignaling.obj("candidate",c.sdp,"sdpMid",c.sdpMid,"sdpMLineIndex",c.sdpMLineIndex));}catch(Exception ignored){}}
            public void onIceCandidatesRemoved(IceCandidate[] c){}
            public void onAddStream(MediaStream s){}
            public void onRemoveStream(MediaStream s){}
            public void onDataChannel(DataChannel c){}
            public void onRenegotiationNeeded(){}
            public void onAddTrack(RtpReceiver r,MediaStream[] streams){if(r.track() instanceof VideoTrack){video=(VideoTrack)r.track();video.addSink(renderer);}}
        });
        if(peer==null)throw new IllegalStateException("WebRTC unavailable");
        RtpTransceiver.RtpTransceiverInit recv=new RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY);
        peer.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,recv);
        peer.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO,recv);
        String[][] specs={{"control","controlV1"},{"input","1.0"},{"message","messageV1"},{"chat","chatV1"}};
        for(String[] spec:specs){
            DataChannel.Init init=new DataChannel.Init();init.protocol=spec[1];
            if(spec[0].equals("input")){init.ordered=false;init.maxRetransmits=0;}
            DataChannel ch=peer.createDataChannel(spec[0],init);channels.put(spec[0],ch);
            if(spec[0].equals("message"))ch.registerObserver(new DataChannel.Observer(){
                public void onBufferedAmountChange(long n){}
                public void onStateChange(){}
                public void onMessage(DataChannel.Buffer b){if(!b.binary&&b.data.remaining()<65536)messages.add(StandardCharsets.UTF_8.decode(b.data.duplicate()).toString());}
            });
        }
    }
    private static class Sdp implements SdpObserver {
        final CompletableFuture<SessionDescription> result=new CompletableFuture<>();
        public void onCreateSuccess(SessionDescription s){result.complete(s);}
        public void onSetSuccess(){result.complete(null);}
        public void onCreateFailure(String s){result.completeExceptionally(new IllegalStateException(s));}
        public void onSetFailure(String s){onCreateFailure(s);}
        SessionDescription await()throws Exception{return result.get(20,TimeUnit.SECONDS);}
    }
    private void pause(long ms)throws Exception{if(closed)throw new InterruptedException();Thread.sleep(ms);}
    private static Object unwrap(JSONObject o)throws Exception{Object v=o.opt("exchangeResponse");if(v instanceof String)return new JSONTokener((String)v).nextValue();return v==null?o:v;}
    void start(String title,String transfer,Status status){worker.submit(()->{try{
        status.update("Requesting Xbox session");api.start(title);
        boolean ready=false,sent=false;
        for(int i=0;i<240;i++){String s=api.state().optString("state");if(s.equals("Provisioned")){ready=true;break;}if(s.equals("ReadyToConnect")&&!sent){api.connect(transfer);sent=true;}if(Arrays.asList("Failed","Stopped","Closed","Ended","Terminated","Cancelled").contains(s))throw new IllegalStateException("Session ended");pause(1000);}
        if(!ready)throw new IllegalStateException("Provisioning timeout");
        status.update("Negotiating native WebRTC");
        Sdp create=new Sdp();peer.createOffer(create,new MediaConstraints());SessionDescription offer=create.await();
        Sdp local=new Sdp();peer.setLocalDescription(local,offer);local.await();api.offer(offer.description);
        String answer="";
        for(int i=0;i<60;i++){Object v=unwrap(api.answer());if(v instanceof JSONObject)answer=((JSONObject)v).optString("sdp");if(!answer.isEmpty())break;pause(500);}
        if(answer.isEmpty())throw new IllegalStateException("Missing SDP answer");
        Sdp remote=new Sdp();peer.setRemoteDescription(remote,new SessionDescription(SessionDescription.Type.ANSWER,answer));remote.await();
        for(int i=0;i<80&&!gathering;i++)pause(100);
        JSONArray candidates=new JSONArray();for(JSONObject c:ice)candidates.put(c);api.sendIce(candidates);
        for(int i=0;i<60;i++){Object v=unwrap(api.ice());if(v instanceof JSONObject){JSONObject o=(JSONObject)v;v=o.has("iceCandidates")?o.opt("iceCandidates"):o.opt("candidates");}
            if(v instanceof JSONArray){JSONArray a=(JSONArray)v;for(int j=0;j<a.length();j++){JSONObject c=a.optJSONObject(j);if(c==null)continue;String candidate=c.optString("candidate").replaceFirst("^a=","");String mid=c.optString("sdpMid");int index=c.optInt("sdpMLineIndex",-1);if(index<0){int n=-1;for(String line:answer.split("\\r?\\n")){if(line.startsWith("m="))n++;if(line.equals("a=mid:"+mid)){index=n;break;}}}if(index>=0&&candidate.startsWith("candidate:"))peer.addIceCandidate(new IceCandidate(mid,index,candidate));}if(a.length()>0)break;}if(answer.contains("a=candidate:"))break;pause(500);}
        for(int i=0;i<45&&!connected;i++)pause(1000);
        if(!connected)throw new IllegalStateException("RTC connection timeout");
        status.update("Connected");
        maintenance.scheduleWithFixedDelay(()->{try{api.keepalive();}catch(Exception e){status.update("Keepalive failed");}},25,25,TimeUnit.SECONDS);
        loop();
    }catch(Exception e){if(!closed)status.update("Native stream failed: "+e.getClass().getSimpleName());}finally{try{api.close();}catch(Exception ignored){}}});}
    private boolean open(String n){return channels.get(n).state()==DataChannel.State.OPEN;}
    private void send(String n,JSONObject o){if(open(n))channels.get(n).send(new DataChannel.Buffer(ByteBuffer.wrap(o.toString().getBytes(StandardCharsets.UTF_8)),false));}
    private void binary(ByteBuffer b){if(open("input")&&channels.get("input").bufferedAmount()<8192)channels.get("input").send(new DataChannel.Buffer(b,true));}
    private void message(String target,JSONObject content)throws Exception{send("message",CrossMatchaSignaling.obj("type","Message","id",UUID.randomUUID().toString(),"cv","","target","/streaming"+target,"content",content.toString()));}
    private void loop()throws Exception{
        boolean m=false,c=false,i=false,ack=false,added=false;
        while(!closed){
            if(!m&&open("message")){m=true;send("message",CrossMatchaSignaling.obj("type","Handshake","version","messageV1","id",UUID.randomUUID().toString(),"cv","0"));}
            if(!c&&open("control")){c=true;send("control",CrossMatchaSignaling.obj("message","authorizationRequest","accessKey","4BDB3609-C1F1-4195-9B37-FEFF45DA8B8E"));}
            if(!i&&open("input")){i=true;binary(input.hello());}
            String raw;while((raw=messages.poll())!=null){JSONObject o=new JSONObject(raw);if(!ack&&o.optString("type").equals("HandshakeAck")){ack=true;message("/systemUi/configuration",CrossMatchaSignaling.obj("version",new JSONArray(Arrays.asList(0,2,0)),"systemUis",new JSONArray()));message("/properties/clientappinstallidchanged",CrossMatchaSignaling.obj("clientAppInstallId",UUID.randomUUID().toString()));message("/characteristics/orientationchanged",CrossMatchaSignaling.obj("orientation",0));message("/characteristics/touchinputenabledchanged",CrossMatchaSignaling.obj("touchInputEnabled",false));message("/characteristics/dimensionschanged",CrossMatchaSignaling.obj("horizontal",1280,"vertical",720,"preferredWidth",1280,"preferredHeight",720,"safeAreaLeft",0,"safeAreaTop",0,"safeAreaRight",1280,"safeAreaBottom",720,"supportsCustomResolution",true));}if(o.optString("target").equals("/streaming/sessionLifetimeManagement/serverInitiatedDisconnect")){send("message",CrossMatchaSignaling.obj("type","TransactionComplete","id",o.optString("id"),"content","","cv",""));return;}}
            if(ack&&open("input")&&open("control")){if(!added){added=true;send("control",CrossMatchaSignaling.obj("message","gamepadChanged","gamepadIndex",0,"wasAdded",true));}binary(input.packet());}
            pause(16);
        }
    }
    public void close(){if(closed)return;closed=true;maintenance.shutdownNow();worker.shutdownNow();new Thread(()->{try{worker.awaitTermination(35,TimeUnit.SECONDS);}catch(InterruptedException ignored){}if(video!=null)video.removeSink(renderer);for(DataChannel c:channels.values()){c.close();c.dispose();}peer.close();peer.dispose();factory.dispose();renderer.release();egl.release();}).start();}
}
