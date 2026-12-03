package com.zt.volte5g

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.ServiceManager
import android.app.IActivityManager
import android.system.Os
import android.telephony.SubscriptionManager
import android.telephony.ims.ImsMmTelManager
import android.telephony.ims.RegistrationManager
import rikka.shizuku.ShizukuBinderWrapper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 读取每张 SIM 的 IMS 注册状态。
 *
 * 为什么需要 Shizuku 委托：ImsMmTelManager.getRegistrationState 会校验
 * READ_PRIVILEGED_PHONE_STATE 之类的一级权限，普通应用即使声明了也拿不到。
 * 这里借用已有的「shell 权限委托」链路（与写入覆写同一条），在有 Shizuku 授权时查询。
 *
 * 读不到时的处理原则：**如实标成“无权限 / 超时 / 失败”，绝不折算成“未注册”**。
 * 把查询失败显示成未注册，会让用户误以为是运营商问题，去反复重装、改配置。
 */
object ImsProbe {

    private const val TIMEOUT_MS = 3_000L

    // 串行执行，避免与正在进行的覆写写入争用委托身份
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ims-probe").apply { isDaemon = true }
    }

    /**
     * 专门给 getRegistrationState 回调用的执行器。
     *
     * 这是必须与上面的 executor 分开的：回调若跑在同一个单线程里，
     * 而该线程正阻塞在 latch.await 上等待回调，就会自己等自己，必然超时。
     * 之前「一直显示查询超时」正是这个原因。
     */
    private val callbackExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ims-callback").apply { isDaemon = true }
    }

    // 同一时刻只允许一次查询：回前台会自动刷新，慢机上可能叠加
    private val inFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    /** 结果回到主线程 */
    fun queryAsync(context: Context, onResult: (List<ImsStatus>) -> Unit) {
        val appContext = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        if (!inFlight.compareAndSet(false, true)) return
        executor.execute {
            val result = runCatching { queryBlocking(appContext) }
                .getOrElse { emptyList() }
            main.post {
                inFlight.set(false)
                onResult(result)
            }
        }
    }

    private fun queryBlocking(context: Context): List<ImsStatus> {
        val sm = context.getSystemService(SubscriptionManager::class.java)
            ?: return emptyList()
        val subs = runCatching { sm.activeSubscriptionInfoList }.getOrNull() ?: return emptyList()
        if (subs.isEmpty()) return emptyList()

        // 没有 Shizuku 授权就不尝试委托，直接把原因写清楚
        val canDelegate = runCatching {
            rikka.shizuku.Shizuku.pingBinder() &&
                rikka.shizuku.Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        if (!canDelegate) {
            return subs.map { info ->
                ImsStatus(
                    subId = info.subscriptionId,
                    slotIndex = info.simSlotIndex,
                    carrierName = (info.displayName ?: info.carrierName)?.toString(),
                    registration = ImsRegistration.PERMISSION_DENIED,
                    detail = "未授权 Shizuku，无法借用系统权限",
                )
            }
        }

        var am: IActivityManager? = null
        var delegated = false
        try {
            am = IActivityManager.Stub.asInterface(
                ShizukuBinderWrapper(ServiceManager.getService(Context.ACTIVITY_SERVICE))
            )
            delegated = Delegation.start(am, Os.getuid())
        } catch (e: Throwable) {
            Logs.w("IMS 查询委托失败: ${e.javaClass.simpleName} ${e.message}")
        }

        try {
            return subs.map { info -> queryOne(info.subscriptionId, info.simSlotIndex, (info.displayName ?: info.carrierName)?.toString(), delegated) }
        } finally {
            if (delegated && am != null) {
                // 清理失败不影响查询结果，只记录
                if (!Delegation.stop(am)) Logs.w("IMS 查询后委托清理失败")
            }
        }
    }

    private fun queryOne(subId: Int, slotIndex: Int, carrier: String?, delegated: Boolean): ImsStatus {
        return try {
            // createForSubscriptionId 是 @hide：项目一贯用反射/隐藏 API 豁免访问
            val mgr = createManager(subId)
            val latch = CountDownLatch(1)
            val holder = java.util.concurrent.atomic.AtomicInteger(-1)
            mgr.getRegistrationState(callbackExecutor) { value: Int ->
                holder.set(value)
                latch.countDown()
            }
            val finished = latch.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            // 必须等回调之后再取值：提前取到的是初始值 -1，会被误判成「不支持」
            val state = holder.get()
            if (!finished) {
                return ImsStatus(
                    subId, slotIndex, carrier,
                    ImsRegistration.TIMEOUT,
                    detail = "等待 getRegistrationState 回调超时",
                )
            }
            val registration = when (state) {
                RegistrationManager.REGISTRATION_STATE_REGISTERED -> ImsRegistration.REGISTERED
                RegistrationManager.REGISTRATION_STATE_REGISTERING -> ImsRegistration.REGISTERING
                RegistrationManager.REGISTRATION_STATE_NOT_REGISTERED -> ImsRegistration.NOT_REGISTERED
                else -> ImsRegistration.UNSUPPORTED
            }
            ImsStatus(
                subId = subId,
                slotIndex = slotIndex,
                carrierName = carrier,
                registration = registration,
                volte = capabilityOf { mgr.isAdvancedCallingSettingEnabled },
                vowifi = capabilityOf { mgr.isVoWiFiSettingEnabled },
                // VoNR 没有可靠的公开查询入口；宁可不显示，也不猜
                vonr = Capability.UNKNOWN,
                detail = if (delegated) null else "委托未建立，结果可能被系统拒绝",
            )
        } catch (e: Throwable) {
            ImsStatus.fromThrowable(subId, slotIndex, carrier, e)
        }
    }

    /** ImsMmTelManager.createForSubscriptionId 在 SDK 中是 @hide，运行时反射获取 */
    private fun createManager(subId: Int): ImsMmTelManager {
        Hidden.exemptAll()
        val method = ImsMmTelManager::class.java.getDeclaredMethod(
            "createForSubscriptionId", Int::class.javaPrimitiveType
        )
        method.isAccessible = true
        return method.invoke(null, subId) as ImsMmTelManager
    }

    private inline fun capabilityOf(block: () -> Boolean): Capability = try {
        if (block()) Capability.AVAILABLE else Capability.UNAVAILABLE
    } catch (e: Throwable) {
        Capability.UNKNOWN
    }

    /** 供诊断用：当前进程 uid，便于判断委托是否生效 */
    fun currentUid(): Int = Process.myUid()
}
