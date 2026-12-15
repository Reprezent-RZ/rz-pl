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
        byte[] b=new byte[length];int i=0;while(i<length){int n=in.read(b,i,length-i);if(n<0)throw new EOFException();i+=n;}return b;
    }
    private static byte[] upstream(URL url,long total,long offset,int length) throws IOException {
        if(offset<0||length<0||offset>total-length)throw new IOException("invalid upstream range");
        byte[] all=new byte[length];int done=0, attempts=0;
        while(done<length){
            if(++attempts>32||Thread.currentThread().isInterrupted())throw new IOException("range interrupted");
            long start=offset+done, end=offset+length-1;
            HttpURLConnection c=connect(url);
            try{
                c.setRequestProperty("Range","bytes="+start+"-"+end);
                if(c.getResponseCode()!=206)throw new IOException("upstream range failed");
                String header=c.getHeaderField("Content-Range");
                Matcher m=RESPONSE.matcher(header==null?"":header);
                if(!m.matches()||Long.parseLong(m.group(1))!=start||Long.parseLong(m.group(3))!=total)throw new IOException("invalid upstream range");
                long last=Long.parseLong(m.group(2));
                if(last<start||last>end)throw new IOException("invalid upstream length");
                int n=(int)(last-start+1);
                try(InputStream in=c.getInputStream()){byte[] b=exact(in,n);System.arraycopy(b,0,all,done,n);}
                done+=n;
            }finally{c.disconnect();}
        }
        return all;
    }
    // Demand-driven transport: retains a bounded range connection across adjacent reads.
    // The existing block transport remains available if a streaming connection fails.
    private static final class StreamingSource implements RzArchiveRangeReader.Source {
        private final URL url;
        private final long total, limit;
        private HttpURLConnection connection;
        private InputStream input;
        private long next, last;
        private boolean fallback;
        private long requests, received, retries, timeouts;
        private void report(){android.util.Log.d("RzArchive", "requests="+requests+" received="+received+" retries="+retries+" timeouts="+timeouts+" fallback="+fallback);}
        StreamingSource(URL url,long total,long limit) {
            this.url=url;this.total=total;this.limit=limit;
        }
        private void disconnect() {
            if(connection!=null)connection.disconnect();
            if(input!=null)try{input.close();}catch(IOException ignored){}
            connection=null;input=null;
        }
        private void open(long offset) throws IOException {
            disconnect();
            connection=connect(url);
            requests++;
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setRequestProperty("Range","bytes="+offset+"-"+(limit-1));
            if(connection.getResponseCode()!=206)throw new IOException("stream range failed");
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
            if(fallback)return upstream(url,total,offset,length);
            byte[] data=new byte[length];int done=0, failures=0;
            while(done<length){
                if(Thread.currentThread().isInterrupted()){disconnect();throw new IOException("stream interrupted");}
                try {
                    if(input==null||next!=offset+done||next>last)open(offset+done);
                    int n=input.read(data,done,(int)Math.min(length-done,last-next+1));
                    if(n<0)throw new EOFException("stream truncated");
                    if(n==0)throw new IOException("empty stream read");
                    done+=n;next+=n;received+=n;
                    if(next>last)disconnect();
                }catch(IOException e){
                    disconnect();
                    if(e instanceof SocketTimeoutException)timeouts++;
                    retries++;
                    if(++failures>=5){
                        fallback=true;
                        byte[] tail=upstream(url,total,offset+done,length-done);
                        System.arraycopy(tail,0,data,done,tail.length);
                        break;
                    }
                    if(failures>1)try{Thread.sleep(1000L<<(failures-2));}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IOException("stream interrupted");}
                }
            }
            return data;
        }
        @Override public synchronized void close(){disconnect();report();}
    }
    public static boolean matches(String address) {
        try{URL u=new URL(address);return u.getPath().endsWith("/rzplayer.mkv");}catch(Exception e){return false;}
    }
    public static Session prepare(String address) throws Exception {
        URL descriptor=new URL(address);
        HttpURLConnection c=connect(descriptor);
        byte[] body;
        try{
            c.setRequestProperty("X-RZ-Player-Archive","1");
            if(c.getResponseCode()!=200)throw new IOException("archive unavailable");
            try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1){if(out.size()+n>524288)throw new IOException("descriptor too large");out.write(b,0,n);}body=out.toByteArray();
            }
        }finally{c.disconnect();}
        JSONObject j=new JSONObject(new String(body,StandardCharsets.UTF_8));Arrays.fill(body,(byte)0);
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
            list.add(new RzArchiveRangeReader.Part(new StreamingSource(u,total,off+len),off,len));
        }
        RzArchiveRangeReader reader=new RzArchiveRangeReader(list,size,key,iv,mode);
        Arrays.fill(key,(byte)0);Arrays.fill(iv,(byte)0);
        try{return new Session(reader, "mp4".equals(j.optString("media", "mkv")));}catch(Exception e){reader.close();throw e;}
    }
    public static final class Session implements AutoCloseable {
        private final RzArchiveRangeReader reader;
        private final ServerSocket server;
        private final String path;
        private final String mime;
        private final ExecutorService workers=new ThreadPoolExecutor(0,4,30,TimeUnit.SECONDS,new SynchronousQueue<>());
        private final Set<Socket> clients=Collections.synchronizedSet(new HashSet<>());
        private volatile boolean closed=false;
        private final java.util.concurrent.atomic.AtomicLong generation=new java.util.concurrent.atomic.AtomicLong();
        private final Thread acceptor;
        Session(RzArchiveRangeReader reader, boolean mp4) throws IOException {
            this.reader=reader;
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
                long ticket=generation.incrementAndGet();
                for(long pos=start;pos<=end&&!closed&&generation.get()==ticket;){
                    int n=(int)Math.min(CHUNK,end-pos+1);
                    byte[] data=reader.read(pos,n);if(generation.get()!=ticket||closed)break;out.write(data);out.flush();pos+=n;
                }
            }catch(Exception ignored){/* no credentials, paths or crypto in logs */}
            finally{clients.remove(s);}
        }
        private static void header(OutputStream out,String status,String fields)throws IOException{
            out.write(("HTTP/1.1 "+status+"\r\n"+fields+"Cache-Control: no-store\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));out.flush();
        }
        public void close(){
            if(closed)return;closed=true;generation.incrementAndGet();try{server.close();}catch(IOException ignored){}
            synchronized(clients){for(Socket s:clients)try{s.close();}catch(IOException ignored){}}
            workers.shutdownNow();new Thread(reader::close,"rz-archive-cleanup").start();
        }
    }
}
