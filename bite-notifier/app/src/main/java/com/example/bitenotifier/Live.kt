package com.example.bitenotifier

/** サービス → 設定画面へ、現在の判定値を伝えるための同一プロセス内の受け渡し口。 */
object Live {
    @Volatile var ratioPercent: Float = -1f   // 直近の一致割合（-1 = 未計測）
    @Volatile var message: String = "停止中"
    @Volatile var detected: Boolean = false
}
