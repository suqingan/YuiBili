package com.yuilittle.bili

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 画中画小窗的操作通道。
 *
 * Android 的小窗画面本身不接收普通点击（点击会交给系统的小窗 UI），
 * 唯一能让用户「在小窗里暂停 / 快进 / 关闭」的方式是
 * [android.app.PictureInPictureParams.Builder.setActions] 提供的系统菜单按钮。
 * 这里的广播就是把那些按钮的点击送回当前播放页。
 */
internal object PipActionBus {

    const val ACTION_TOGGLE_PLAY = "com.yuilittle.bili.pip.TOGGLE_PLAY"
    const val ACTION_FORWARD = "com.yuilittle.bili.pip.FORWARD"
    const val ACTION_CLOSE = "com.yuilittle.bili.pip.CLOSE"

    /** 当前前台的播放页注册的处理器；页面销毁时置空。 */
    @Volatile
    var handler: ((String) -> Unit)? = null
}

/** 仅接收本 App 自己发出的画中画操作（manifest 中 exported=false）。 */
class PipActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val action = intent?.action ?: return
        PipActionBus.handler?.invoke(action)
    }
}
