package com.vera.selfpact
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract as DC
import org.json.JSONObject
import java.time.LocalDate
import java.util.zip.ZipInputStream

/** File transport adapter only. No decisions, UI or ledger writes. */
internal class BackupReviewDataSource(
    private val context: Context,
    override val track: ReviewTrack,
    private val folderUri: String
) : ReviewDataSource {
    override fun readDay(date:LocalDate):ReviewSourceDay {
        val kind=track.storageKey;val tree=Uri.parse(folderUri);require(tree.toString().isNotBlank()){ "请先选择备份文件夹" }
        val children=DC.buildChildDocumentsUriUsingTree(tree,DC.getTreeDocumentId(tree))
        data class Candidate(val name:String,val id:String,val modified:Long)
        val files=mutableListOf<Candidate>()
        context.contentResolver.query(children,arrayOf(DC.Document.COLUMN_DOCUMENT_ID,DC.Document.COLUMN_DISPLAY_NAME,DC.Document.COLUMN_LAST_MODIFIED),null,null,null) .let{requireNotNull(it){"文件夹读取未返回结果"}}.use{c->while(c.moveToNext()){
            val n=c.getString(1) ?: continue
            if(if(kind=="plan") n.endsWith(".zip",true)||n.endsWith(".json",true) else n.endsWith(".it",true))
                files+=Candidate(n,c.getString(0),if(c.isNull(2))0L else c.getLong(2))
        }}
        require(files.isNotEmpty()){ "文件夹内没有备份" }
        var failure:Exception?=null
        // Some Android document providers report LAST_MODIFIED=0. Use the filename
        // timestamp as a tie-breaker so new auto-backups are preferred in those folders.
        for(f in files.sortedWith(compareByDescending<Candidate>{it.modified}.thenByDescending{it.name}).take(if(track==ReviewTrack.PLAN)1 else 16)) try {
            val uri=DC.buildDocumentUriUsingTree(tree,f.id)
            val bytes=requireNotNull(context.contentResolver.openInputStream(uri)){"无法打开备份"}.use{it.readReviewBytes()}
            if(track==ReviewTrack.PLAN) return TimeBricksBackupCodec.read(bytes,date,java.time.ZoneId.systemDefault()).let{it.copy(sourceLabel="时间积木备份文件：${f.name}")}
            val text=ZipInputStream(bytes.inputStream()).use { zip ->
                var found:String?=null;var ent=zip.nextEntry
                while(ent!=null) {
                    if(ent.name.substringAfterLast('/')=="itime.db3.json") {found=zip.readReviewBytes().toString(Charsets.UTF_8);break}
                    ent=zip.nextEntry
                }
                requireNotNull(found){"备份缺少数据文件"}
            }
            return ReviewSourceDay(date,parseActual(JSONObject(text),date),"爱时间备份文件：${f.name}")
        }catch(e:Exception){failure=e}
        throw IllegalStateException("无法读取有效备份：${failure?.message}")
    }
}
