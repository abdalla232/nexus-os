package com.nexus.os

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

internal class ChatAttachment(val name:String,val mime:String,val bytes:ByteArray,val thumbnail:ImageBitmap?=null){
    fun json()=JSONObject().put("name",name).put("mime",mime)
        .put("data",Base64.encodeToString(bytes,Base64.NO_WRAP))
    val image get()=mime.startsWith("image/")
}

internal object ChatAttachmentReader {
    private const val IMAGE_LIMIT=2*1024*1024
    private const val SOURCE_LIMIT=8*1024*1024
    private const val TEXT_LIMIT=32*1024
    private val suffixes=setOf("txt","md","csv","json","log","py","kt","java","js","ts","xml","yaml","yml","sh","html","css","toml","sql")
    // Call only from IO dispatcher. No persistent URI grants or broad storage permissions.
    fun read(context:Context,uri:Uri):ChatAttachment {
        val resolver=context.contentResolver
        val supplied=resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{
            if(it.moveToFirst())it.getString(0) else null
        }
        val name=(supplied?:"attachment").map{if(it=='/'||it=='\\'||it.code<32||it.code==127) '_' else it}.joinToString("").take(120)
        require(name.isNotBlank()&&name!="."&&name!="..")
        val mime=resolver.getType(uri).orEmpty()
        val isImage=mime=="image/jpeg"||mime=="image/png"
        require(isImage||name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT) in suffixes){"Unsupported attachment format"}
        val limit=if(isImage)SOURCE_LIMIT else TEXT_LIMIT
        val data=resolver.openInputStream(uri)?.use{stream->
            val out=ByteArrayOutputStream()
            val buffer=ByteArray(8192)
            while(true){
                val n=stream.read(buffer)
                if(n<0)break
                require(out.size()+n<=limit){"Attachment exceeds size limit"}
                out.write(buffer,0,n)
            }
            out.toByteArray()
        }?:error("Cannot read attachment")
        require(data.isNotEmpty())
        if(!isImage){
            val text=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(data)).toString()
            require(text.isNotBlank()&&text.none{it.code<32&&it!='\t'&&it!='\n'&&it!='\r'}){"Not a UTF-8 text file"}
            return ChatAttachment(name,"text/plain",data)
        }
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(data,0,data.size,bounds)
        require(bounds.outWidth in 1..16000&&bounds.outHeight in 1..16000&&bounds.outMimeType==mime){"Invalid image"}
        if(data.size<=IMAGE_LIMIT&&maxOf(bounds.outWidth,bounds.outHeight)<=2048)return imageAttachment(name,mime,data)
        var sample=1
        while(maxOf(bounds.outWidth,bounds.outHeight)/sample>1600)sample*=2
        val bitmap=BitmapFactory.decodeByteArray(data,0,data.size,BitmapFactory.Options().apply{inSampleSize=sample})
            ?:error("Image decode failed")
        try{
            val out=ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.JPEG,88,out))
            val encoded=out.toByteArray()
            require(encoded.size in 1..IMAGE_LIMIT){"Compressed image too large"}
            return imageAttachment(name,"image/jpeg",encoded)
        }finally{bitmap.recycle()}
    }
    private fun imageAttachment(name:String,mime:String,data:ByteArray):ChatAttachment {
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(data,0,data.size,bounds)
        var sample=1
        while(maxOf(bounds.outWidth,bounds.outHeight)/sample>384)sample*=2
        val thumbnail=BitmapFactory.decodeByteArray(data,0,data.size,BitmapFactory.Options().apply{inSampleSize=sample})
            ?:error("Image preview decode failed")
        return ChatAttachment(name,mime,data,thumbnail.asImageBitmap())
    }
}
