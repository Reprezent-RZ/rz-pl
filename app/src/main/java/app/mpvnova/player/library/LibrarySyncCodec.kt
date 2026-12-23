package app.mpvnova.player.library

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal object LibrarySyncCodec {
    private const val ALPHABET="ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val random=SecureRandom()
    private val header="RZSYNC2".toByteArray(Charsets.US_ASCII)
    fun newCode():String=(1..20).map{ALPHABET[random.nextInt(ALPHABET.length)]}.joinToString("").chunked(5).joinToString("-")
    fun normalize(code:String):String=code.uppercase(java.util.Locale.ROOT).filterNot{it=='-'||it.isWhitespace()}
    fun valid(code:String)=normalize(code).let{it.length==20&&it.all{ch->ch in ALPHABET}}
    private fun key(code:String):SecretKeySpec{
        require(valid(code))
        return SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(("RZ Player sync v2:"+normalize(code)).toByteArray(Charsets.UTF_8)),"AES")
    }
    fun encrypt(code:String,plain:ByteArray):ByteArray{
        require(plain.size<=15*1024*1024)
        val nonce=ByteArray(12).also(random::nextBytes)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key(code),GCMParameterSpec(128,nonce));cipher.updateAAD(header)
        return header+nonce+cipher.doFinal(plain)
    }
    fun decrypt(code:String,data:ByteArray):ByteArray{
        require(data.size in (header.size+12+16)..(16*1024*1024))
        require(data.copyOfRange(0,header.size).contentEquals(header))
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(code),GCMParameterSpec(128,data.copyOfRange(header.size,header.size+12)));cipher.updateAAD(header)
        return cipher.doFinal(data,header.size+12,data.size-header.size-12)
    }
    // Remote lock serializes read/merge/write. A device only broadcasts its differences
    // from the last successful round, so an unchanged stale position cannot resurrect a deletion.
    fun merge(base:Map<String,String>,local:Map<String,String>,remote:Map<String,String>):Map<String,String>{
        val result=remote.toMutableMap()
        for(key in base.keys+local.keys)if(base[key]!=local[key]){
            val value=local[key]
            if(value==null)result.remove(key) else result[key]=value
        }
        return result
    }
}
