package com.nexus.os

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Only the local bridge key is stored here, never a ChatGPT OAuth credential. */
internal class PairingVault(context:Context){
    private val prefs=context.getSharedPreferences("nexus_connection_private",Context.MODE_PRIVATE)
    private val alias="nexus_pairing_v1"
    private fun store()=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
    private fun key(create:Boolean):SecretKey{
        val existing=store().getKey(alias,null) as? SecretKey
        if(existing!=null)return existing
        check(create)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }
    fun hasSaved()=prefs.contains("sealed")
    fun save(secret:String){
        check(Regex("[0-9a-f]{64}").matches(secret))
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key(true))
        val payload=cipher.doFinal(secret.toByteArray(Charsets.US_ASCII))
        check(prefs.edit().putString("sealed",Base64.encodeToString(cipher.iv+payload,Base64.NO_WRAP)).commit())
    }
    fun read():String?{
        val raw=prefs.getString("sealed",null)?:return null
        val data=Base64.decode(raw,Base64.NO_WRAP)
        check(data.size==92)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(false),GCMParameterSpec(128,data.copyOfRange(0,12)))
        return String(cipher.doFinal(data.copyOfRange(12,data.size)),Charsets.US_ASCII).also{
            check(Regex("[0-9a-f]{64}").matches(it))
        }
    }
    fun forget(){
        check(prefs.edit().remove("sealed").commit())
        store().deleteEntry(alias)
    }
}

internal object SavedBridgePairing {
    private val hex=Regex("[0-9a-f]{64}")
    private fun bytes(s:String):ByteArray{
        check(hex.matches(s))
        return ByteArray(32){s.substring(it*2,it*2+2).toInt(16).toByte()}
    }
    private fun encode(b:ByteArray)=b.joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
    private fun mac(secret:String,message:String):String{
        val m=Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(bytes(secret),"HmacSHA256"))
        return encode(m.doFinal(message.toByteArray(Charsets.US_ASCII)))
    }
    suspend fun connect(secret:String):String=withContext(Dispatchers.IO){
        check(hex.matches(secret)){"Invalid saved pairing code"}
        val nonce=encode(ByteArray(32).also{SecureRandom().nextBytes(it)})
        val c=URL("http://127.0.0.1:18765/pair/challenge?nonce="+nonce).openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try{
            c.instanceFollowRedirects=false;c.connectTimeout=2500;c.readTimeout=2500;c.useCaches=false
            check(c.responseCode==200){"Saved pairing unavailable"}
            val body=c.inputStream.bufferedReader(Charsets.UTF_8).use{reader->
                val out=StringBuilder();val buffer=CharArray(256)
                while(true){val n=reader.read(buffer);if(n<0)break;check(out.length+n<=1024);out.append(buffer,0,n)}
                out.toString()
            }
            val reply=JSONObject(body)
            check(reply.optInt("version")==1)
            val boot=reply.getString("boot")
            val proof=reply.getString("proof")
            check(hex.matches(boot)&&hex.matches(proof))
            check(MessageDigest.isEqual(bytes(proof),bytes(mac(secret,"nexus-server-v1:"+boot+":"+nonce)))){"Bridge identity mismatch"}
            mac(secret,"nexus-bearer-v1:"+boot)
        }finally{c.disconnect()}
    }
}
