package com.panel.launcher

import android.content.ComponentName
import android.content.Intent
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.UserHandle
import android.view.SurfaceControl

/**
 * Android's handshake for swiping home with a home app other than the built-in one. The home
 * intent says which app is closing; we answer with where its icon is, and Android flies the app's
 * real window there. Optionally we also hand over a small surface showing the icon, which Android
 * moves along underneath the window as it fades. No permission is involved.
 */
class GestureLanding private constructor(
    val component: ComponentName,
    val user: UserHandle,
    private val reply: Message,
) {
    /** Tells Android where to land. May be called again when the icon's [surface] is ready. */
    fun answer(position: RectF, surface: SurfaceControl?, onLanded: () -> Unit) {
        landed = onLanded
        val finish = Message.obtain().apply { replyTo = messenger }
        val answer = Message.obtain()
        answer.copyFrom(reply)
        answer.data = Bundle().apply {
            putParcelable("gesture_nav_contract_icon_position", position)
            putParcelable("gesture_nav_contract_surface_control", surface)
            putParcelable("gesture_nav_contract_finish_callback", finish)
        }
        runCatching { answer.replyTo.send(answer) }
    }

    companion object {
        private const val CONTRACT = "gesture_nav_contract_v1"

        private var landed: (() -> Unit)? = null

        // One messenger for everything, so the system never holds on to old screens.
        private val messenger = Messenger(Handler(Looper.getMainLooper()) {
            landed?.invoke()
            landed = null
            true
        })

        @Suppress("DEPRECATION")
        fun from(intent: Intent): GestureLanding? = runCatching {
            val b = intent.getBundleExtra(CONTRACT) ?: return null
            intent.removeExtra(CONTRACT)
            val component = b.getParcelable<ComponentName>(Intent.EXTRA_COMPONENT_NAME) ?: return null
            val user = b.getParcelable<UserHandle>(Intent.EXTRA_USER) ?: return null
            val reply = b.getParcelable<Message>("android.intent.extra.REMOTE_CALLBACK") ?: return null
            if (reply.replyTo == null) null else GestureLanding(component, user, reply)
        }.getOrNull()
    }
}
