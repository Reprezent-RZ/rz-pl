package app.mpvnova.player.archive;

import org.json.JSONObject;
import org.json.JSONArray;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

public final class RzArchiveProxy {
    private static final Pattern RANGE = Pattern.compile("bytes=(\\d*)-(\\d*)");
    private static final Pattern RESPONSE = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");
    private static final int CHUNK=256*1024;
    private static final ThreadLocal<Request> CURRENT =
        new ThreadLocal<>();

    private static final class Cancelled extends IOException {
        Cancelled(){super("request cancelled");}
    }

    private static final class Request {
        private volatile boolean cancelled;
        private final Socket client;

        Request(Socket client){
            this.client=client;
        }
        private HttpURLConnection active;

        synchronized void attach(HttpURLConnection c)
                throws IOException {
            if(cancelled)throw new Cancelled();
            active=c;
        }

        synchronized void detach(HttpURLConnection c){
            if(active==c)active=null;
        }

        synchronized void release(HttpURLConnection c)
                throws IOException {
            check();
            if(active==c)active=null;
        }

        void check() throws IOException {
            if(cancelled || Thread.currentThread().isInterrupted())
                throw new Cancelled();
        }

        synchronized void delay(long ms) throws IOException {
            check();
            long until=System.nanoTime()+ms*1000000L;
            while(!cancelled){
                long left=until-System.nanoTime();
                if(left<=0)break;
                try{wait(Math.max(1,left/1000000L));}
                catch(InterruptedException e){
                    Thread.currentThread().interrupt();
                    throw new Cancelled();
                }
            }
            check();
        }

        void cancel(){
            HttpURLConnection c;
            synchronized(this){
                if(cancelled)return;
                cancelled=true;
                c=active;
                active=null;
                notifyAll();
            }
            try{client.close();}
            catch(IOException ignored){}
            if(c!=null){
                Thread t=new Thread(c::disconnect,
                    "rz-http-cancel");
                t.setDaemon(true);
                t.start();
            }
        }
    }

    static void checkRequest() throws IOException {
        Request r=CURRENT.get();
        if(r!=null)r.check();
        else if(Thread.currentThread().isInterrupted())
            throw new Cancelled();
    }

    private static void attach(HttpURLConnection c)
            throws IOException {
        Request r=CURRENT.get();
        if(r!=null)r.attach(c);
    }

    private static void detach(HttpURLConnection c){
        Request r=CURRENT.get();
        if(r!=null)r.detach(c);
    }

    private static void release(HttpURLConnection c)
            throws IOException {
        Request r=CURRENT.get();
        if(r!=null)r.release(c);
    }

    private static void retryDelay(long ms)
            throws IOException {
        Request r=CURRENT.get();
        if(r!=null){r.delay(ms);return;}
        try{Thread.sleep(ms);}
        catch(InterruptedException e){
            Thread.currentThread().interrupt();
            throw new Cancelled();
        }
    }

    private static byte[] hex(String s,int n) throws IOException {
        if(s.length()!=2*n || !s.matches("[0-9a-fA-F]+"))throw new IOException("invalid descriptor");
        byte[] b=new byte[n];for(int i=0;i<n;i++)b[i]=(byte)Integer.parseInt(s.substring(2*i,2*i+2),16);return b;
    }
    private static HttpURLConnection connect(URL url) throws IOException {
        if(!"https".equals(url.getProtocol())||url.getUserInfo()!=null)throw new IOException("HTTPS required");
        HttpURLConnection c=(HttpURLConnection)url.openConnection();
        c.setInstanceFollowRedirects(false);c.setConnectTimeout(12000);c.setReadTimeout(20000);
        c.setRequestProperty("Accept-Encoding","identity");c.setUseCaches(false);return c;
    }
    private static byte[] exact(InputStream in,int length) throws IOException {
        byte[] b=new byte[length];int i=0;while(i<length){checkRequest();int n=in.read(b,i,length-i);if(n<0)throw new EOFException();if(n==0)throw new IOException("empty upstream read");i+=n;}return b;
    }
    private static byte[] upstream(URL url,long total,long offset,int length) throws IOException {
        if(offset<0||length<0||offset>total-length)throw new IOException("invalid upstream range");
        byte[] all=new byte[length];int done=0, attempts=0;
        while(done<length){
            checkRequest();if(++attempts>32)throw new IOException("range interrupted");
            long start=offset+done, end=offset+length-1;
            HttpURLConnection c=connect(url);
            try{
                attach(c);
                c.setConnectTimeout(5000);
                c.setReadTimeout(5000);
                checkRequest();
                c.setRequestProperty("Range","bytes="+start+"-"+end);
                requirePartial(c.getResponseCode());
                String header=c.getHeaderField("Content-Range");
                Matcher m=RESPONSE.matcher(header==null?"":header);
                if(!m.matches()||Long.parseLong(m.group(1))!=start||Long.parseLong(m.group(3))!=total)throw new IOException("invalid upstream range");
                long last=Long.parseLong(m.group(2));
                if(last<start||last>end)throw new IOException("invalid upstream length");
                int n=(int)(last-start+1);
                try(InputStream in=c.getInputStream()){byte[] b=exact(in,n);System.arraycopy(b,0,all,done,n);}
                done+=n;
            }finally{detach(c);c.disconnect();}
        }
        checkRequest();
        return all;
    }
    private static final class ExpiredUrl extends IOException {
        ExpiredUrl(){super("upstream URL unavailable");}
    }

    private static void requirePartial(int status) throws IOException {
        if(status==401 || status==403 || status==404 || status==410)
            throw new ExpiredUrl();
        if(status!=206)
            throw new IOException("upstream range failed");
    }

    private static JSONObject fetchDescriptor(URL url) throws IOException {
        HttpURLConnection c=connect(url);
        try{
            attach(c);
            checkRequest();
            c.setConnectTimeout(5000);
            c.setReadTimeout(5000);
            c.setRequestProperty("X-RZ-Player-Archive","1");
            if(c.getResponseCode()!=200)
                throw new IOException("descriptor unavailable");

            try(InputStream in=c.getInputStream();
                ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] b=new byte[4096];
                int n;
                while((n=in.read(b))!=-1){
                    checkRequest();
                    if(n==0 || out.size()+n>524288)
                        throw new IOException("invalid descriptor body");
                    out.write(b,0,n);
                }
                byte[] body=out.toByteArray();
                try{
                    return new JSONObject(
                        new String(body,StandardCharsets.UTF_8));
                }catch(Exception e){
                    throw new IOException("invalid descriptor");
                }finally{
                    Arrays.fill(body,(byte)0);
                }
            }
        }finally{
            detach(c);
            c.disconnect();
        }
    }

    private static URL validatedPartUrl(String address)
            throws IOException {
        URL u=new URL(address);
        String host=u.getHost().toLowerCase(Locale.ROOT);
        if(!"https".equals(u.getProtocol()) ||
            u.getUserInfo()!=null ||
            (u.getPort()!=-1 && u.getPort()!=443) ||
            !(host.equals("webshare.cz") ||
              host.endsWith(".webshare.cz") ||
              host.equals("wsfiles.cz") ||
              host.endsWith(".wsfiles.cz")))
            throw new IOException("invalid upstream host");
        return u;
    }

    private static byte[] descriptorFingerprint(JSONObject j)
            throws IOException {
        try{
            java.security.MessageDigest md=
                java.security.MessageDigest.getInstance("SHA-256");

            JSONArray identity=new JSONArray();
            identity.put(j.getInt("version"));
            identity.put(j.getString("format"));
            identity.put(j.getLong("size"));
            identity.put(j.optString("media","mkv"));
            identity.put(j.optString("key","").toLowerCase(Locale.ROOT));
            identity.put(j.optString("iv","").toLowerCase(Locale.ROOT));

            JSONArray parts=j.getJSONArray("parts");
            if(parts.length()==0 || parts.length()>512)
                throw new IOException("invalid parts");

            for(int i=0;i<parts.length();i++){
                JSONObject row=parts.getJSONObject(i);
                URL u=validatedPartUrl(row.getString("url"));

                JSONArray part=new JSONArray();
                part.put(row.getLong("total"));
                part.put(row.getLong("offset"));
                part.put(row.getLong("length"));

                // Conservative identity: allow query renewal,
                // but reject an unexpected archive path.
                part.put(u.getHost().toLowerCase(Locale.ROOT));
                part.put(u.getPath());
                identity.put(part);
            }

            return md.digest(
                identity.toString().getBytes(StandardCharsets.UTF_8));
        }catch(Exception e){
            throw new IOException("invalid archive identity");
        }
    }

    private static final class UrlRecovery {
        private final URL descriptor;
        private final byte[] fingerprint;
        private URL[] urls;
        private final ArrayDeque<Long> attempts=new ArrayDeque<>();

        UrlRecovery(URL descriptor,JSONObject initial)
                throws Exception {
            this.descriptor=descriptor;
            fingerprint=descriptorFingerprint(initial);
            urls=extractUrls(initial);
        }

        private static URL[] extractUrls(JSONObject j)
                throws Exception {
            JSONArray p=j.getJSONArray("parts");
            URL[] result=new URL[p.length()];
            for(int i=0;i<p.length();i++)
                result[i]=validatedPartUrl(
                    p.getJSONObject(i).getString("url"));
            return result;
        }

        synchronized URL refresh(int index,URL previous)
                throws IOException {
            checkRequest();

            if(!urls[index].toExternalForm().equals(
                    previous.toExternalForm()))
                return urls[index];

            long now=System.nanoTime();
            while(!attempts.isEmpty() &&
                  now-attempts.peekFirst()>=60000000000L)
                attempts.removeFirst();

            if(attempts.size()>=2)
                throw new IOException("URL recovery limit");

            attempts.addLast(now);

            try{
                JSONObject updated=fetchDescriptor(descriptor);
                checkRequest();

                if(!java.security.MessageDigest.isEqual(
                        fingerprint,descriptorFingerprint(updated)))
                    throw new IOException("archive identity changed");

                URL[] renewed=extractUrls(updated);

                if(renewed[index].toExternalForm().equals(
                        previous.toExternalForm()))
                    throw new IOException("URL not renewed");

                urls=renewed;
                android.util.Log.d("RzArchive","URL recovery successful");
                return urls[index];

            }catch(Cancelled e){
                throw e;
            }catch(Exception e){
                checkRequest();
                android.util.Log.d("RzArchive","URL recovery unavailable");
                throw new IOException("URL recovery failed");
            }
        }
    }

    // Demand-driven transport: retains a bounded range connection across adjacent reads.
    // The existing block transport remains available if a streaming connection fails.
    private static final class StreamingSource implements RzArchiveRangeReader.Source {
        private URL url;
        private final UrlRecovery recovery;
        private final int partIndex;
        private final long total, limit;
        private HttpURLConnection connection;
        private InputStream input;
        private long next, last;
        private boolean fallback;
        private long requests, received, retries, timeouts;
        private void report(){android.util.Log.d("RzArchive", "requests="+requests+" received="+received+" retries="+retries+" timeouts="+timeouts+" fallback="+fallback);}
        StreamingSource(URL url,long total,long limit,
                        UrlRecovery recovery,int partIndex) {
            this.url=url;this.total=total;this.limit=limit;
            this.recovery=recovery;this.partIndex=partIndex;
        }

        private byte[] blockRead(long offset,int length)
                throws IOException {
            try{
                return upstream(url,total,offset,length);
            }catch(ExpiredUrl e){
                checkRequest();
                url=recovery.refresh(partIndex,url);
                return upstream(url,total,offset,length);
            }
        }
        private void disconnect() {
            if(connection!=null){
                detach(connection);
                connection.disconnect();
            }
            if(input!=null)try{input.close();}catch(IOException ignored){}
            connection=null;input=null;
        }
        private void open(long offset) throws IOException {
            disconnect();
            checkRequest();
            connection=connect(url);
            attach(connection);
            requests++;
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setRequestProperty("Range","bytes="+offset+"-"+(limit-1));
            requirePartial(connection.getResponseCode());
            String h=connection.getHeaderField("Content-Range");
            Matcher m=RESPONSE.matcher(h==null?"":h);
            if(!m.matches()||Long.parseLong(m.group(1))!=offset||
                Long.parseLong(m.group(3))!=total)throw new IOException("invalid stream range");
            last=Long.parseLong(m.group(2));
            if(last<offset||last>=limit)throw new IOException("invalid stream length");
            String encoding=connection.getHeaderField("Content-Encoding");
            if(encoding!=null&&!"identity".equalsIgnoreCase(encoding))throw new IOException("unexpected encoding");
            String length=connection.getHeaderField("Content-Length");
            if(length!=null&&!Long.toString(last-offset+1).equals(length.trim()))throw new IOException("invalid content length");
            input=connection.getInputStream();next=offset;
        }
        @Override public synchronized byte[] read(long offset,int length) throws IOException {
            if(offset<0||length<0||offset>limit-length)throw new IOException("invalid stream request");
            checkRequest();
            if(fallback)return blockRead(offset,length);
            byte[] data=new byte[length];int done=0, failures=0;
            try {
            while(done<length){
                checkRequest();
                try {
                    if(input==null||next!=offset+done||next>last)open(offset+done);
                    attach(connection);
                    checkRequest();
                    int n=input.read(data,done,(int)Math.min(length-done,last-next+1));
                    if(n<0)throw new EOFException("stream truncated");
                    if(n==0)throw new IOException("empty stream read");
                    done+=n;next+=n;received+=n;checkRequest();
                    if(next>last)disconnect();
                }catch(IOException e){
                    disconnect();
                    checkRequest();
                    if(e instanceof Cancelled)throw e;
                    if(e instanceof ExpiredUrl){
                        url=recovery.refresh(partIndex,url);
                        retries++;
                        continue;
                    }
                    if(e instanceof SocketTimeoutException){
                        timeouts++;
                        android.util.Log.d("RzArchive",
                            "watchdog: no upstream data for 5s");
                    }
                    retries++;
                    if(++failures>=5){
                        checkRequest();
                        fallback=true;
                        byte[] tail=blockRead(offset+done,length-done);
                        System.arraycopy(tail,0,data,done,tail.length);
                        break;
                    }
                    if(failures>1)retryDelay(1000L<<(failures-2));
                }
            }
            checkRequest();
            if(connection!=null)release(connection);
            return data;
            }catch(IOException e){
                disconnect();
                throw e;
            }
        }
        @Override public synchronized void close(){disconnect();report();}
    }
    public static boolean matches(String address) {
        try{URL u=new URL(address);return u.getPath().endsWith("/rzplayer.mkv");}catch(Exception e){return false;}
    }
    public static Session prepare(String address) throws Exception {
        URL descriptor=new URL(address);
        JSONObject j=fetchDescriptor(descriptor);
        UrlRecovery recovery=new UrlRecovery(descriptor,j);
        if(j.getInt("version")!=1)throw new IOException("unsupported archive");
        String format=j.getString("format"),mode;
        switch(format){
            case "rar5-store":case "rar4-store":case "7z-aes-store":mode="cbc";break;
            case "zip-aes-store":mode="ctr";break;
            case "raw-store":mode="raw";break;
            default:throw new IOException("unsupported archive");
        }
        long size=j.getLong("size");byte[] key=new byte[0],iv=new byte[0];
        if(!"raw".equals(mode)){
            String k=j.getString("key");
            int len=k.length()/2;
            if(len!=16&&len!=24&&len!=32)throw new IOException("invalid key");
            key=hex(k,len);
        }
        if("cbc".equals(mode))iv=hex(j.getString("iv"),16);
        JSONArray p=j.getJSONArray("parts");List<RzArchiveRangeReader.Part> list=new ArrayList<>();
        if(p.length()==0||p.length()>512)throw new IOException("invalid parts");
        for(int i=0;i<p.length();i++){
            JSONObject row=p.getJSONObject(i);URL u=new URL(row.getString("url"));
            String host=u.getHost().toLowerCase(Locale.ROOT);
            if(!"https".equals(u.getProtocol())||u.getUserInfo()!=null||(u.getPort()!=-1&&u.getPort()!=443)||
                !(host.equals("webshare.cz")||host.endsWith(".webshare.cz")||host.equals("wsfiles.cz")||host.endsWith(".wsfiles.cz")))throw new IOException("invalid upstream host");
            long total=row.getLong("total"),off=row.getLong("offset"),len=row.getLong("length");
            if(total<=0||off<0||len<=0||off>total-len)throw new IOException("invalid part");
            list.add(new RzArchiveRangeReader.Part(new StreamingSource(u,total,off+len,recovery,i),off,len));
        }
        RzArchiveRangeReader reader=new RzArchiveRangeReader(list,size,key,iv,mode);
        Arrays.fill(key,(byte)0);Arrays.fill(iv,(byte)0);
        try{return new Session(reader, "mp4".equals(j.optString("media", "mkv")), format, p.length());}catch(Exception e){reader.close();throw e;}
    }
    public static final class Session implements AutoCloseable {
        private final RzArchiveRangeReader reader;
        private final ServerSocket server;
        private final String path;
        private final String mime;
        private final String format;
        private final int partCount;
        public String getFormat(){return format;}
        public int getPartCount(){return partCount;}
        private final ExecutorService workers=new ThreadPoolExecutor(0,4,30,TimeUnit.SECONDS,new SynchronousQueue<>());
        private final Set<Socket> clients=Collections.synchronizedSet(new HashSet<>());
        private volatile boolean closed=false;
        private final Object requestLock=new Object();
        private final Set<Request> requests=new HashSet<>();
        private Request playback;
        private long cancellations;
        private static final long AUX_LIMIT=1024L*1024L;

        private Request begin(Socket client,long length) throws IOException {
            Request r=new Request(client);
            Request previous=null;
            synchronized(requestLock){
                if(closed)throw new Cancelled();
                requests.add(r);
                if(length>AUX_LIMIT){
                    previous=playback;
                    playback=r;
                    if(previous!=null)cancellations++;
                }
            }
            if(previous!=null){
                previous.cancel();
                android.util.Log.d("RzArchive",
                    "previous playback cancelled");
            }
            return r;
        }

        private void finish(Request r){
            synchronized(requestLock){
                requests.remove(r);
                if(playback==r)playback=null;
            }
        }
        private final Thread acceptor;
        Session(RzArchiveRangeReader reader, boolean mp4, String format, int partCount) throws IOException {
            this.reader=reader;
            this.format=format;
            this.partCount=partCount;
            byte[] token=new byte[24];new SecureRandom().nextBytes(token);
            StringBuilder t=new StringBuilder();for(byte b:token)t.append(String.format(Locale.ROOT,"%02x",b&255));
            path="/"+t+(mp4?"/video.mp4":"/video.mkv");
            mime=mp4?"video/mp4":"video/x-matroska";
            server=new ServerSocket();server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),0));
            acceptor=new Thread(()->{
                while(!closed){
                    try{
                        Socket s=server.accept();clients.add(s);
                        try{workers.execute(()->serve(s));}catch(RejectedExecutionException e){clients.remove(s);s.close();}
                    }catch(IOException e){if(!closed)close();break;}
                }
            },"rz-archive-accept");acceptor.start();
        }
        public String getUrl(){return "http://127.0.0.1:"+server.getLocalPort()+path;}
        private static String line(InputStream in) throws IOException {
            ByteArrayOutputStream b=new ByteArrayOutputStream();
            for(int i=0;i<8192;i++){int c=in.read();if(c<0)throw new EOFException();if(c==10)return new String(b.toByteArray(),StandardCharsets.US_ASCII).trim();b.write(c);}
            throw new IOException("header too long");
        }
        private void serve(Socket s){
            Request requestState=null;
            try(Socket active=s){
                s.setSoTimeout(10000);InputStream in=new BufferedInputStream(s.getInputStream());OutputStream out=new BufferedOutputStream(s.getOutputStream(),65536);
                String[] request=line(in).split(" ");if(request.length!=3||!path.equals(request[1])||!("GET".equals(request[0])||"HEAD".equals(request[0]))){header(out,"404 Not Found","Content-Length: 0\r\n");return;}
                String range=null;boolean complete=false;
                for(int i=0;i<64;i++){String l=line(in);if(l.isEmpty()){complete=true;break;}if(l.regionMatches(true,0,"Range:",0,6))range=l.substring(6).trim();}
                if(!complete)return;
                long size=reader.size(),start=0,end=size-1;
                if(range!=null){
                    Matcher m=RANGE.matcher(range);
                    try{
                        if(!m.matches())throw new NumberFormatException();
                        if(m.group(1).isEmpty()){long suffix=Long.parseLong(m.group(2));if(suffix<=0)throw new NumberFormatException();start=Math.max(0,size-suffix);}
                        else{start=Long.parseLong(m.group(1));if(!m.group(2).isEmpty())end=Math.min(end,Long.parseLong(m.group(2)));}
                        if(start>=size||start>end)throw new NumberFormatException();
                    }catch(NumberFormatException e){header(out,"416 Range Not Satisfiable","Content-Range: bytes */"+size+"\r\nContent-Length: 0\r\n");return;}
                }
                header(out,range==null?"200 OK":"206 Partial Content","Content-Type: "+mime+"\r\nAccept-Ranges: bytes\r\nContent-Length: "+(end-start+1)+"\r\n"+(range==null?"":"Content-Range: bytes "+start+"-"+end+"/"+size+"\r\n"));
                if("HEAD".equals(request[0]))return;
                requestState=begin(s,end-start+1);
                CURRENT.set(requestState);
                for(long pos=start;pos<=end&&!closed;){
                    requestState.check();
                    int n=(int)Math.min(CHUNK,end-pos+1);
                    byte[] data=reader.read(pos,n);
                    requestState.check();
                    out.write(data);
                    out.flush();
                    pos+=n;
                }
            }catch(Exception ignored){/* no credentials, paths or crypto in logs */}
            finally{
                CURRENT.remove();
                if(requestState!=null)finish(requestState);
                clients.remove(s);
            }
        }
        private static void header(OutputStream out,String status,String fields)throws IOException{
            out.write(("HTTP/1.1 "+status+"\r\n"+fields+"Cache-Control: no-store\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));out.flush();
        }
        public void close(){
            List<Request> pending;
            synchronized(requestLock){
                if(closed)return;
                closed=true;
                pending=new ArrayList<>(requests);
            }
            for(Request r:pending)r.cancel();
            android.util.Log.d("RzArchive",
                "cancelled playback requests="+cancellations);
            try{server.close();}catch(IOException ignored){}
            synchronized(clients){for(Socket s:clients)try{s.close();}catch(IOException ignored){}}
            workers.shutdownNow();new Thread(reader::close,"rz-archive-cleanup").start();
        }
    }
}
