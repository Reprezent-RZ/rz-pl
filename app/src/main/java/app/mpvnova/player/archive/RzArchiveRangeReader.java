package app.mpvnova.player.archive;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** A bounded random-access view over one continuous AES-CBC encrypted RAR STORE member.
 * Archive headers and intermediate volume bytes are excluded by the supplied layout.
 * Does not perform authentication or archive parsing; those belong to the descriptor producer.
 */
public final class RzArchiveRangeReader implements AutoCloseable {
    public interface Source { byte[] read(long offset, int length) throws IOException; default void close() {} }
    public static final class Part {
        final Source source;
        final long offset, length;
        public Part(Source source, long offset, long length) {
            if (source == null || offset < 0 || length <= 0 || offset > Long.MAX_VALUE-length) throw new IllegalArgumentException("invalid part");
            this.source=source; this.offset=offset; this.length=length;
        }
    }
    private static final int MAX_READ=4*1024*1024;
    private final List<Part> parts;
    private final long[] starts;
    private final byte[] key, initialIv;
    private final long size, cipherSize;
    private final String mode;
    private boolean closed;
    private Cipher ctrCipher;
    private int activePart=-1;
    private final java.util.LinkedHashMap<Long,byte[]> cache=new java.util.LinkedHashMap<>(16,0.75f,true);
    private final long cacheLimit=Math.max(4L<<20,Math.min(32L<<20,Runtime.getRuntime().maxMemory()/32));
    private long cacheBytes, hits, misses;
    private byte[] remember(long pos,byte[] data){
        if(data.length!=256*1024)return data;
        byte[] old=cache.put(pos,data.clone());if(old!=null){cacheBytes-=old.length;Arrays.fill(old,(byte)0);}
        cacheBytes+=data.length;
        while(cacheBytes>cacheLimit){java.util.Iterator<byte[]> it=cache.values().iterator();byte[] b=it.next();it.remove();cacheBytes-=b.length;Arrays.fill(b,(byte)0);}
        return data;
    }
    public synchronized String cacheStats(){return "hits="+hits+" misses="+misses+" bytes="+cacheBytes;}
    private long previousEnd=-1;
    private final byte[] previousCipher=new byte[16];
    public RzArchiveRangeReader(List<Part> parts, long size, byte[] key, byte[] iv) {
        this(parts,size,key,iv,"cbc");
    }
    public RzArchiveRangeReader(List<Part> parts,long size,byte[] key,byte[] iv,String mode) {
        if(parts==null||parts.isEmpty()||parts.size()>512||size<=0||size>Long.MAX_VALUE-15)throw new IllegalArgumentException("invalid layout");
        if(!"cbc".equals(mode)&&!"ctr".equals(mode)&&!"raw".equals(mode))throw new IllegalArgumentException("invalid mode");
        if(!"raw".equals(mode)&&(key==null||(key.length!=16&&key.length!=24&&key.length!=32)))throw new IllegalArgumentException("invalid key");
        if("cbc".equals(mode)&&(iv==null||iv.length!=16))throw new IllegalArgumentException("invalid iv");
        if("ctr".equals(mode)&&size>68719476720L)throw new IllegalArgumentException("CTR limit");
        this.mode=mode;
        this.parts=new ArrayList<>(parts); this.size=size;
        starts=new long[parts.size()+1];
        for (int i=0;i<parts.size();i++) { if(starts[i]>Long.MAX_VALUE-parts.get(i).length) throw new IllegalArgumentException("size overflow"); starts[i+1]=starts[i]+parts.get(i).length; }
        cipherSize=starts[parts.size()];
        if(cipherSize!=("cbc".equals(mode)?((size+15)&~15L):size)) throw new IllegalArgumentException("ciphertext length is inconsistent with STORE data");
        this.key=key==null?new byte[0]:key.clone(); initialIv=iv==null?new byte[0]:iv.clone();
    }
    public long size(){return size;}
    private int partAt(long position) {
        int i=Arrays.binarySearch(starts,position);
        return i>=0?i:-i-2;
    }
    private byte[] encrypted(long pos,int count) throws IOException {
        if(pos<0 || count<0 || pos>cipherSize-count) throw new EOFException("invalid ciphertext range");
        byte[] result=new byte[count];int done=0;
        while(done<count){
            int i=partAt(pos); Part part=parts.get(i);
            if(activePart!=i){if(activePart>=0)parts.get(activePart).source.close();activePart=i;}
            int n=(int)Math.min(count-done,starts[i+1]-pos);
            byte[] data=part.source.read(part.offset+pos-starts[i],n);
            if(data.length!=n) throw new EOFException("truncated volume range");
            System.arraycopy(data,0,result,done,n);pos+=n;done+=n;
        }
        return result;
    }
    public synchronized byte[] read(long pos,int count) throws IOException {
        if(closed) throw new IOException("reader closed");
        RzArchiveProxy.checkRequest();
        if(pos<0 || count<0 || count>MAX_READ || pos>size-count) throw new IOException("invalid plaintext range");
        if(count==0)return new byte[0];
        byte[] cached=cache.get(pos);if(cached!=null&&cached.length==count){hits++;return cached.clone();}misses++;
        if("raw".equals(mode))return remember(pos,encrypted(pos,count));
        if("ctr".equals(mode)){
            long start=pos&~15L;
            int skip=(int)(pos-start);
            byte[] data=encrypted(pos,count);
            byte[] counters=new byte[((skip+count+15)/16)*16];
            for(int i=0;i<counters.length;i+=16){
                long n=start/16+i/16+1;
                for(int j=0;j<4;j++)counters[i+j]=(byte)(n>>>(8*j));
            }
            try{
                if(ctrCipher==null){ctrCipher=Cipher.getInstance("AES/ECB/NoPadding");ctrCipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key,"AES"));}
                byte[] stream=ctrCipher.doFinal(counters);
                for(int i=0;i<count;i++)data[i]^=stream[skip+i];
                Arrays.fill(stream,(byte)0);return remember(pos,data);
            }catch(java.security.GeneralSecurityException e){throw new IOException("archive decryption failed",e);}
        }
        long start=pos&~15L, end=(pos+count+15)&~15L;
        // Preceding ciphertext block supplies CBC IV for arbitrary seeks; it can itself span volumes.
        boolean reuse=start!=0 && previousEnd==start;
        long fetchStart=start==0||reuse?start:start-16;
        byte[] cipherBytes=encrypted(fetchStart,(int)(end-fetchStart));
        byte[] iv=start==0?initialIv:reuse?previousCipher:Arrays.copyOf(cipherBytes,16);
        int skipCipher=start==0||reuse?0:16;
        try {
            Cipher cipher=Cipher.getInstance("AES/CBC/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,new SecretKeySpec(key,"AES"),new IvParameterSpec(iv));
            byte[] plain=cipher.doFinal(cipherBytes,skipCipher,cipherBytes.length-skipCipher);
            System.arraycopy(cipherBytes,cipherBytes.length-16,previousCipher,0,16);
            previousEnd=end;
            int skipPlain=(int)(pos-start);
            byte[] result=Arrays.copyOfRange(plain,skipPlain,skipPlain+count);
            Arrays.fill(plain,(byte)0);return remember(pos,result);
        } catch(java.security.GeneralSecurityException e){throw new IOException("archive decryption failed",e);}
    }
    @Override public synchronized void close(){closed=true;ctrCipher=null;for(byte[] b:cache.values())Arrays.fill(b,(byte)0);cache.clear();cacheBytes=0;for(Part part:parts)part.source.close();activePart=-1;Arrays.fill(key,(byte)0);Arrays.fill(initialIv,(byte)0);Arrays.fill(previousCipher,(byte)0);previousEnd=-1;}
}
