package com.example.gatherguide

/** サービス → 設定画面へ、現在の判定状況を伝えるための同一プロセス内の受け渡し口。 */
object Live {
    @Volatile var step: String = "停止中"
    @Volatile var detail: String = ""
}
