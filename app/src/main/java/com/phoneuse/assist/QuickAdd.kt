package com.phoneuse.assist

import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.phoneuse.R
import com.phoneuse.i18n.tr
import com.phoneuse.widget.OneTapWidgetReceiver

/**
 * v0.0.85 (Joyride-style quick setup): one-tap "add to Quick Settings" and "add the home-screen widget" buttons in
 * Settings. Android 13+ shows its own add-tile dialog; the widget is pinned through `requestPinAppWidget` on
 * launchers that support it (Galaxy One UI does). When the phone refuses, a short toast says how to add it by hand.
 */
object QuickAdd {

    /** Asks the system to add [SessionTileService] to Quick Settings. */
    fun addTile(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            toast(context, tr("Open Quick Settings › edit and add the Daisy tile by hand", "빠른 설정을 열어 편집에서 데이지 타일을 직접 추가해 주세요"))
            return false
        }
        return try {
            val manager = context.getSystemService(StatusBarManager::class.java)
            if (manager == null) {
                toast(context, tr("Open Quick Settings › edit and add the Daisy tile by hand", "빠른 설정을 열어 편집에서 데이지 타일을 직접 추가해 주세요"))
                return false
            }
            manager.requestAddTileService(
                ComponentName(context, SessionTileService::class.java),
                tr("Daisy session", "데이지 세션"),
                Icon.createWithResource(context, R.mipmap.ic_launcher),
                context.mainExecutor,
            ) { result ->
                when (result) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                        toast(context, tr("Daisy tile added to Quick Settings", "빠른 설정에 데이지 타일을 추가했어요"))
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                        toast(context, tr("The Daisy tile is already in Quick Settings", "데이지 타일이 이미 빠른 설정에 있어요"))
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED ->
                        toast(context, tr("Tile not added", "타일을 추가하지 않았어요"))
                }
            }
            true
        } catch (e: RuntimeException) {
            toast(context, tr("Open Quick Settings › edit and add the Daisy tile by hand", "빠른 설정을 열어 편집에서 데이지 타일을 직접 추가해 주세요"))
            false
        }
    }

    /** Asks the launcher to pin the one-tap Daisy widget to the home screen. */
    fun pinWidget(context: Context): Boolean {
        return try {
            val manager = AppWidgetManager.getInstance(context)
            if (manager == null || !manager.isRequestPinAppWidgetSupported) {
                toast(context, tr("Long-press the home screen › Widgets › Daisy › One-tap widget", "홈 화면을 길게 눌러 › 위젯 › 데이지 › 한 번에 부르기 위젯을 추가해 주세요"))
                return false
            }
            manager.requestPinAppWidget(ComponentName(context, OneTapWidgetReceiver::class.java), null, null)
        } catch (e: RuntimeException) {
            toast(context, tr("Long-press the home screen › Widgets › Daisy › One-tap widget", "홈 화면을 길게 눌러 › 위젯 › 데이지 › 한 번에 부르기 위젯을 추가해 주세요"))
            false
        }
    }

    private fun toast(context: Context, text: String) {
        Handler(Looper.getMainLooper()).post { Toast.makeText(context, text, Toast.LENGTH_LONG).show() }
    }
}
