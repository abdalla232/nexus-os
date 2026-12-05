package com.nexus.os

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.io.ByteArrayOutputStream
import java.util.Locale

// Only known public image CDN paths. Token metadata is not trusted.
internal fun safeTokenLogo(raw:String?,source:String):String? {
    if(raw.isNullOrBlank()||raw.length>512)return null
    val uri=try{URI(raw)}catch(_:Exception){return null}
    if(uri.scheme!="https"||uri.rawUserInfo!=null||uri.port!=-1||uri.rawFragment!=null)return null
    val path=uri.rawPath?:return null
    return when(source){
        "GMGN"->raw.takeIf{uri.rawAuthority=="gmgn.ai"&&uri.rawQuery==null&&
            Regex("/external-res/[A-Za-z0-9_-]{1,200}\\.(png|jpe?g|webp)",RegexOption.IGNORE_CASE).matches(path)}
        "DEX"->raw.takeIf{uri.rawAuthority=="cdn.dexscreener.com"&&
            Regex("/cms/images/[A-Za-z0-9_-]{1,200}(\\.(png|jpe?g|webp))?",RegexOption.IGNORE_CASE).matches(path)&&
            (uri.rawQuery==null||uri.rawQuery.split("&").size<=8&&uri.rawQuery.split("&").all{
                Regex("(width|height|quality)=[0-9]{1,4}|fit=(crop|contain|cover|fill|inside|outside)|format=(auto|png|jpg|jpeg|webp)").matches(it)
            })}
        else->null
    }
}
private object TokenLogoCache {
    private const val MAX_BYTES=512*1024
    private val cache=object:LruCache<String,Bitmap>(4*1024*1024){
        override fun sizeOf(key:String,value:Bitmap)=value.allocationByteCount
    }
    private val failed=LruCache<String,Long>(64)
    private val permits=Semaphore(3)
    private val stripes=Array(8){Mutex()}
    suspend fun get(url:String):Bitmap?=withContext(Dispatchers.IO){
        cache.get(url)?.let{return@withContext it}
        stripes[(url.hashCode() and Int.MAX_VALUE)%stripes.size].withLock{
            cache.get(url)?.let{return@withLock it}
            if((failed.get(url)?:0L)>SystemClock.elapsedRealtime())return@withLock null
            val bitmap=permits.withPermit{
                try{download(url)}catch(e:CancellationException){throw e}catch(_:Exception){null}
            }
            if(bitmap!=null){cache.put(url,bitmap);failed.remove(url)}
            else failed.put(url,SystemClock.elapsedRealtime()+60_000L)
            bitmap
        }
    }
    private fun download(url:String):Bitmap?{
        val c=URL(url).openConnection() as HttpsURLConnection
        try{
            c.instanceFollowRedirects=false;c.useCaches=false
            c.connectTimeout=4000;c.readTimeout=4000
            c.setRequestProperty("Accept","image/png,image/jpeg,image/webp")
            if(c.responseCode!=200||c.contentLength>MAX_BYTES)return null
            if(c.contentType?.substringBefore(";")?.trim()?.lowercase(Locale.US) !in setOf("image/png","image/jpeg","image/webp"))return null
            val out=ByteArrayOutputStream()
            val started=SystemClock.elapsedRealtime()
            c.inputStream.use{input->
                val buf=ByteArray(4096)
                while(true){
                    if(SystemClock.elapsedRealtime()-started>6000)return null
                    val n=input.read(buf);if(n<0)break
                    if(out.size()+n>MAX_BYTES)return null
                    out.write(buf,0,n)
                }
            }
            val bytes=out.toByteArray()
            val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
            if(bounds.outWidth !in 1..4096||bounds.outHeight !in 1..4096||
                bounds.outWidth.toLong()*bounds.outHeight>8_000_000L||
                bounds.outMimeType !in setOf("image/png","image/jpeg","image/webp"))return null
            var sample=1
            while(maxOf(bounds.outWidth,bounds.outHeight)/sample>192)sample*=2
            val options=BitmapFactory.Options().apply{inSampleSize=sample;inPreferredConfig=Bitmap.Config.ARGB_8888}
            return BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
        }finally{c.disconnect()}
    }
}
@Composable internal fun TokenLogo(raw:String?,source:String,symbol:String,size:Dp=44.dp){
    val url=remember(raw,source){safeTokenLogo(raw,source)}
    // Key the entire state by URL to prevent a recycled row from displaying a different mint's image.
    key(url){
        val bitmap by produceState<Bitmap?>(null,url){
            value=if(url==null)null else TokenLogoCache.get(url)
        }
        Box(Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),contentAlignment=Alignment.Center){
            val current=bitmap
            if(current!=null)Image(current.asImageBitmap(),contentDescription=null,modifier=Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
            else Text(symbol.filter{it.isLetterOrDigit()}.take(2).uppercase(Locale.ROOT).ifBlank{"?"},style=MaterialTheme.typography.titleSmall,maxLines=1)
        }
    }
}
