package com.local.ktv

import android.app.Activity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText

/**
 * 触屏桥接层：让遥控器优先的 TV 界面在触屏设备上获得与遥控器一致的操作体验。
 *
 * 背景：本应用所有交互围绕焦点(D-pad)设计，控件普遍 focusableInTouchMode=false。
 * 触屏设备上直接点按虽大多能触发系统原生 click，但存在两类问题：
 * 1) 点击后没有任何焦点痕迹：橙色焦点框不跟随手指，遥控器方向键也失去了导航起点；
 * 2) 少数只实现了按键逻辑(OnKeyListener / KEYCODE_DPAD_CENTER)的 TV 控件，
 *    点按落在它们身上时系统原生 click 不会触发，表现为"点了没反应"。
 *
 * 本层只做两件事，其余触摸行为全部保持系统原生：
 * - ACTION_DOWN 落下时：命中测试找到手指下的控件，若是可聚焦控件则调用
 *   requestFocusFromTouch()，让焦点框跟随手指，遥控器可以从手指处继续导航；
 * - ACTION_UP 抬起时：若整次点按没有任何控件消费(原生点击未生效的死区)，
 *   把最近的可聚焦控件聚焦后合成一次 DPAD_CENTER(等同遥控器 OK 键)，
 *   确保"遥控器能操作的控件，触屏同样能操作"。
 *
 * 弹窗(AlertDialog 等)拥有独立窗口，不经过 Activity.dispatchTouchEvent，
 * 因此本层不影响弹窗内的原生触摸行为；EditText 被显式跳过，避免误触输入法。
 */
object TouchBridge {
    /** 点击落下时聚焦手指下的控件，焦点框跟随手指。 */
    fun onTouchDown(activity: Activity, ev: MotionEvent) {
        val target = nearestFocusableAt(activity, ev.x, ev.y) ?: return
        if (target.hasFocus()) return
        target.requestFocusFromTouch()
    }

    /** 原生点击未生效的死区：合成遥控器 OK 键激活手指下的可聚焦控件。 */
    fun onTouchUpUnhandled(activity: Activity, ev: MotionEvent) {
        val target = nearestFocusableAt(activity, ev.x, ev.y) ?: return
        if (!target.hasFocus() && !target.requestFocusFromTouch()) return
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
    }

    /**
     * 命中测试：返回 (x,y) 处最深可见控件向上最近的"可聚焦"控件。
     * 只在 Activity 窗口内查找，跳过不可见子树与 EditText。
     */
    private fun nearestFocusableAt(activity: Activity, x: Float, y: Float): View? {
        val root = activity.window.decorView as? ViewGroup ?: return null
        val hit = hitDeepest(root, x.toInt(), y.toInt(), 0, 0) ?: return null
        return generateSequence(hit) { it.parent as? View }
            .filter { it.visibility == View.VISIBLE && it.isEnabled }
            .firstOrNull { it.isFocusable && it !is EditText }
    }

    private fun hitDeepest(group: ViewGroup, x: Int, y: Int, offX: Int, offY: Int): View? {
        for (index in group.childCount - 1 downTo 0) {
            val child = group.getChildAt(index)
            if (child.visibility != View.VISIBLE) continue
            val left = offX + child.left
            val top = offY + child.top
            if (x < left || y < top || x >= left + child.width || y >= top + child.height) continue
            val deeper = (child as? ViewGroup)?.let { hitDeepest(it, x, y, left, top) }
            return deeper ?: child
        }
        return null
    }

    /** 诊断用途：描述 (x,y) 命中的最深控件（类名/资源id/可点/可焦），供屏幕浮层展示。 */
    fun debugHitInfo(activity: Activity, x: Float, y: Float): String {
        val root = activity.window.decorView as? ViewGroup ?: return "无根视图"
        val hit = hitDeepest(root, x.toInt(), y.toInt(), 0, 0) ?: return "无命中控件"
        val name = buildString {
            append(hit.javaClass.simpleName)
            if (hit.id != View.NO_ID) {
                runCatching { append('#').append(activity.resources.getResourceEntryName(hit.id)) }
            }
        }
        return "命中:$name 点=${hit.isClickable} 焦=${hit.isFocusable}"
    }
}
