package com.spektralab.android.engine.host

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 进程级后台作用域：导出 / 自动冲印 / 批量 / 联系表的编排协程从 `viewModelScope` 迁到这里。
 *
 * 不随 Activity 或 ViewModel 销毁而取消；调度器沿用 `Main.immediate`，与原 `viewModelScope`
 * 默认口径一致，块内的主线程状态读写与 `withContext` 切换不受影响。
 *
 * 注意（B1 边界）：块内仍引用 ViewModel 上的引擎会话与预览状态，这一层状态上移留到后续批次；
 * 本作用域只解决「协程生命周期脱离 ViewModel、后台不被取消」。
 */
internal object BackgroundScope {
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Main.immediate)

    fun launch(block: suspend CoroutineScope.() -> Unit): Job {
        return scope.launch(block = block)
    }
}
