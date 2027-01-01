package im.onecloud.onesdk.internal.android

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import im.onecloud.onesdk.R
import im.onecloud.onesdk.internal.OmPush
import im.onecloud.onesdk.internal.SdkLog

/** OmPush → 시스템 알림 */
internal object NotificationRenderer {
    const val DEFAULT_CHANNEL_ID = "onesdk_default"

    /** 알림 ID(태그가 알림마다 다르므로 상수) */
    const val NOTIFICATION_ID = 0x0E5D

    /** 앱 매니페스트 meta-data: 작은 아이콘(drawable) · 강조 색 */
    const val META_ICON = "im.onecloud.onesdk.notification_icon"
    const val META_COLOR = "im.onecloud.onesdk.notification_color"

    private val log get() = SdkLog.logger

    /** 기본 채널이 없으면 만든다(Android 8 미만에서는 아무 일도 안 함) */
    fun ensureDefaultChannel(context: Context) {
        try {
            val nm = NotificationManagerCompat.from(context)
            if (nm.getNotificationChannelCompat(DEFAULT_CHANNEL_ID) != null) return
            val channel = NotificationChannelCompat.Builder(DEFAULT_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName(context.getString(R.string.onesdk_default_channel_name))
                .build()
            nm.createNotificationChannel(channel)
        } catch (t: Throwable) {
            log.w("기본 알림 채널을 만들지 못했습니다", t)
        }
    }

    fun notificationTag(push: OmPush): String =
        push.tag ?: ("onesdk:" + (push.deliveryId ?: push.token?.hashCode()?.toString() ?: System.currentTimeMillis().toString()))

    /** 호출한 스레드에서 이미지를 받고 알림을 띄운다(메인 스레드에서 부르지 말 것). 띄웠으면 true */
    @SuppressLint("MissingPermission")
    fun display(context: Context, push: OmPush): Boolean {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) {
            log.i("알림 권한이 없어 알림을 표시하지 않습니다")
            return false
        }
        val channelId = resolveChannel(context, nm, push.channel)
        val tag = notificationTag(push)
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(smallIcon(context))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(OpenIntents.pending(context, push, tag, null, push.url))
        push.title?.let { builder.setContentTitle(it) }
        push.body?.let { builder.setContentText(it) }
        push.subtitle?.let { builder.setSubText(it) }
        accentColor(context)?.let { builder.setColor(it) }
        if (push.sound != "none") builder.setDefaults(NotificationCompat.DEFAULT_ALL)

        val large: Bitmap? = push.icon?.let { ImageLoader.download(it, 5_000, 256) }
        val big: Bitmap? = push.image?.let { ImageLoader.download(it, 8_000, 1_024) }
        if (large != null) builder.setLargeIcon(large)
        if (big != null) {
            if (large == null) builder.setLargeIcon(big)
            val style = NotificationCompat.BigPictureStyle().bigPicture(big).bigLargeIcon(null as Bitmap?)
            push.body?.let { style.setSummaryText(it) }
            builder.setStyle(style)
        } else if (push.body != null) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(push.body))
        }
        push.buttons.take(3).forEach { b ->
            builder.addAction(0, b.label, OpenIntents.pending(context, push, tag, b.id, b.url ?: push.url))
        }
        return try {
            nm.notify(tag, NOTIFICATION_ID, builder.build())
            true
        } catch (e: SecurityException) {
            log.w("알림 권한이 없어 표시하지 못했습니다", e)
            false
        } catch (e: RuntimeException) {
            log.e("알림을 표시하지 못했습니다", e)
            false
        }
    }

    private fun resolveChannel(context: Context, nm: NotificationManagerCompat, requested: String?): String {
        if (requested != null && requested != DEFAULT_CHANNEL_ID) {
            if (Build.VERSION.SDK_INT < 26 || nm.getNotificationChannelCompat(requested) != null) return requested
            log.w("알림 채널 '$requested' 이 앱에 없어 기본 채널로 보냅니다 — 앱에서 먼저 만들어 두세요")
        }
        ensureDefaultChannel(context)
        return DEFAULT_CHANNEL_ID
    }

    private fun metaData(context: Context): Bundle? = try {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) {
            pm.getApplicationInfo(context.packageName, PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        }
        info.metaData
    } catch (e: Exception) {
        null
    }

    private fun smallIcon(context: Context): Int {
        val fromMeta = metaData(context)?.getInt(META_ICON, 0) ?: 0
        if (fromMeta != 0) return fromMeta
        val appIcon = context.applicationInfo.icon
        return if (appIcon != 0) appIcon else android.R.drawable.ic_dialog_info
    }

    private fun accentColor(context: Context): Int? {
        val meta = metaData(context) ?: return null
        if (!meta.containsKey(META_COLOR)) return null
        val raw = meta.getInt(META_COLOR, 0)
        return try {
            ContextCompat.getColor(context, raw)
        } catch (e: Resources.NotFoundException) {
            raw // android:value="#RRGGBB" 로 직접 넣은 색
        }
    }
}

/** 알림 클릭 → 트램펄린 Activity PendingIntent */
internal object OpenIntents {
    const val ACTION = "im.onecloud.onesdk.action.NOTIFICATION_OPENED"
    const val EXTRA_PAYLOAD = Links.EXTRA_PAYLOAD
    const val EXTRA_ACTION_ID = "im.onecloud.onesdk.extra.ACTION_ID"
    const val EXTRA_URL = "im.onecloud.onesdk.extra.URL"
    const val EXTRA_TAG = "im.onecloud.onesdk.extra.TAG"

    fun pending(context: Context, push: OmPush, tag: String, actionId: String?, url: String?): PendingIntent {
        val intent = Intent(context, OneSDKNotificationActivity::class.java).apply {
            action = ACTION
            // 알림 · 버튼마다 다른 Intent 가 되도록(엑스트라가 서로 덮이지 않게)
            data = Uri.Builder().scheme("onesdk").authority("notification")
                .appendPath(tag).appendPath(actionId ?: "_").build()
            putExtra(EXTRA_PAYLOAD, push.raw)
            putExtra(EXTRA_ACTION_ID, actionId)
            putExtra(EXTRA_URL, url)
            putExtra(EXTRA_TAG, tag)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= 23) flags = flags or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getActivity(context, (tag + "|" + (actionId ?: "")).hashCode(), intent, flags)
    }
}
