#!/usr/bin/env python3
"""Offline ZIP Deflate experiment: bounded speculative block scan, never serves data."""
import argparse, struct, zipfile, zlib, time

def probe(data, max_output=262144):
    # Repack bit-aligned candidate into a raw DEFLATE stream.
    for bit in range(len(data)*8-24):
        i,s=divmod(bit,8)
        prefix=int.from_bytes(data[i:i+3],"little")>>s
        if prefix&7 != 4 or (prefix>>3)&31 >29 or (prefix>>8)&31 >29:
            continue
        # Bound candidate work; only inspect 64 KiB of input per candidate.
        chunk=data[i:i+65536]
        if s:
            chunk=bytes((a>>s)|((b<<(8-s))&255) for a,b in zip(chunk,chunk[1:]))
        try:
            d=zlib.decompressobj(-15)
            out=d.decompress(chunk,max_output)
            if len(out)>=4096:
                yield bit,len(out)
        except zlib.error:
            pass

def main():
    p=argparse.ArgumentParser()
    p.add_argument("zip")
    p.add_argument("--member")
    p.add_argument("--window",type=int,default=262144)
    a=p.parse_args()
    if not 4096<=a.window<=1048576: p.error("window must be 4096..1048576")
    with zipfile.ZipFile(a.zip) as z, open(a.zip,"rb") as f:
        m=z.getinfo(a.member) if a.member else max((x for x in z.infolist() if not x.is_dir()),key=lambda x:x.file_size)
        if m.flag_bits&1 or m.compress_type!=8: p.error("only unencrypted method 8 supported in this lab")
        f.seek(m.header_offset)
        h=f.read(30)
        if len(h)!=30 or h[:4]!=b"PK\x03\x04": raise ValueError("bad local header")
        n,e=struct.unpack_from("<HH",h,26)
        start=m.header_offset+30+n+e
        for pct in (25,50,70,90):
            offset=m.compress_size*pct//100
            f.seek(start+offset)
            data=f.read(min(a.window,m.compress_size-offset))
            t=time.monotonic()
            hits=[]
            for bit,size in probe(data):
                hits.append((offset*8+bit,size))
                if len(hits)>=8: break
            print(f"{pct}% compressed_offset={offset} bytes_read={len(data)} seconds={time.monotonic()-t:.3f} speculative_candidates={hits}")
        print("Candidates are NOT verified output offsets or safe playback data.")
if __name__=="__main__": main()
