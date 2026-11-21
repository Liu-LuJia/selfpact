package com.vera.selfpact

/** Same persisted choice for settings, manual reads, the daily job and the review screen. */
internal enum class ReviewSourceMode(val value:String,val label:String) {
    API("api","本地 API（推荐）"), BACKUP("backup","备份文件");
    companion object {
        // Preserve v1.6's default for existing installations without an explicit choice.
        fun fromStored(value:String)=if(value==BACKUP.value)BACKUP else API
    }
}
