/*
 * 佳能无线联机（CCAPI over HTTP）。
 * 端点、请求体字段与 advertise 门禁规则取自 open-eos-control (https://github.com/js051/open-eos-control)
 * 的 CcapiClient.kt / CcapiMultipartLiveView.kt，按 Apache-2.0 移植改写；修改清单见 NOTICE.md。
 * 与上游的差别：不用 okhttp / media3，HTTP 与 multipart 解析由本仓的 CanonHttpChannel 承担；
 * 取景只接机身自报的 multipart 与 JPEG 轮询两路，RTP/H.264 留结构位。
 */
package com.spektralab.android.data.tether.canon

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit

/** 一条已发现的 CCAPI 操作：方法 + 机身给出的完整路径（含 /ccapi/verNNN 前缀）。 */
data class CcapiOperation(val method: String, val path: String)

/** 无线侧读上来的一项可控参数。putPath 为空即机身没给写入口，界面按只读呈现。 */
data class CcapiControl(
    val key: String,
    val title: String,
    val group: String,
    val values: List<String>,
    val current: String,
    val writable: Boolean,
    val putPath: String?,
)

data class CcapiMedia(val path: String, val name: String, val isFolder: Boolean)

/**
 * 取景帧坐标几何（机身在 flipdetail 的 info 包里自报）。
 * 归一化坐标要落进 [positionX, positionX+width-1] 这个区间，照上游 CcapiClient L101-106 的算法。
 */
data class CcapiFrameGeometry(
    val positionX: Int,
    val positionY: Int,
    val width: Int,
    val height: Int,
) {
    fun cameraPosition(normalizedX: Double, normalizedY: Double): Pair<Int, Int> {
        val x = positionX + Math.floor(normalizedX * width).toInt()
        val y = positionY + Math.floor(normalizedY * height).toInt()
        return x.coerceIn(positionX, positionX + width - 1) to y.coerceIn(positionY, positionY + height - 1)
    }
}

/**
 * 佳能 CCAPI 客户端。
 *
 * 一条铁律沿用 USB 侧：机身 discovery 没报出来的操作，一律不发请求、界面上也不出现。
 * 上游文档明确写着 CCAPI 的路径带版本号且随机型固件变化（ver100 / ver110 / ver130 / ver140
 * 都实测出现过），所以这里不硬编码任何完整路径，只按后缀在自报清单里找。
 */
class CanonCcapi(
    private val note: (String) -> Unit,
) {

    private var channel: CanonHttpChannel? = null
    private val operations = LinkedHashSet<CcapiOperation>()
    private var prefix = "/ccapi/ver100"
    private var versions: List<String> = emptyList()

    /** 机身自报的取景帧几何；开/关取景时清掉，避免用过旧区间算坐标。 */
    private var cachedGeometry: CcapiFrameGeometry? = null

    /** 机身对 contents 的 &order=desc 支持情况：null 未知，false 时不再重复试。 */
    private var descendingOrderSupported: Boolean? = null

    /** 已自报的操作清单，界面直接列出来当取证依据。 */
    fun advertisedOperations(): List<CcapiOperation> = operations.toList()

    fun protocolVersions(): List<String> = versions

    fun apiPrefix(): String = prefix

    val isConnected: Boolean get() = channel != null

    // ---- 连接与 discovery ------------------------------------------------------

    /**
     * 上游的三步探测顺序照搬：GET /ccapi → GET /ccapi/ → 各版本 /topurlfordev 开发者清单，
     * 最后用 /deviceinformation 兜一份机身身份。任何一步拿到非空操作清单就算成功。
     */
    fun connect(host: String, port: Int): CcapiIdentity {
        val http = CanonHttpChannel(host, port)
        channel = http
        operations.clear()

        val attempted = mutableListOf<String>()
        for (path in listOf("/ccapi", "/ccapi/")) {
            attempted.add("GET $path")
            val response = runCatching { http.request("GET", path) }
                .onFailure { attempted.add("GET $path → ${it.message}") }
                .getOrNull()
            if (response != null && response.isSuccessful) {
                parseDiscovery(response.json(), "GET $path")
                if (operations.isNotEmpty()) break
            } else if (response != null) {
                attempted.add("GET $path → HTTP ${response.status}")
            }
        }

        if (operations.isEmpty()) {
            // 机身没在根路径给清单时，试 Canon 文档的开发者清单（R63 实测在这里报出四个版本、246 条操作）。
            for (candidate in DEV_LIST_CANDIDATES) {
                attempted.add("GET $candidate")
                val response = runCatching { http.request("GET", candidate) }.getOrNull() ?: continue
                if (!response.isSuccessful) {
                    attempted.add("GET $candidate → HTTP ${response.status}")
                    continue
                }
                parseDiscovery(response.json(), "GET $candidate（开发者清单）")
                if (operations.isNotEmpty()) break
            }
        }

        if (operations.isEmpty()) {
            channel = null
            throw CanonHttpException(
                0,
                "没在这台地址上发现 CCAPI 操作清单。试过：" + attempted.joinToString("；").take(400) +
                    "。请确认相机已开启「相机控制 API」，且手机连的是相机自己的 Wi-Fi",
            )
        }

        val identity = readIdentity(http)
        note("无线已连接：${identity.model}，协议 ${versions.joinToString()}，自报操作 ${operations.size} 条")
        return identity
    }

    private fun readIdentity(http: CanonHttpChannel): CcapiIdentity {
        val candidates = buildList {
            versions.forEach { add("/ccapi/$it/deviceinformation") }
            add("/ccapi/deviceinformation")
        }
        for (path in candidates) {
            val json = runCatching { http.request("GET", path).json() }.getOrNull() ?: continue
            return CcapiIdentity(
                manufacturer = json.optString("maker").ifBlank { json.optString("manufacturer") },
                model = json.optString("model").ifBlank { json.optString("valuename") },
                firmware = json.optString("firmware").ifBlank { json.optString("version") },
                serial = json.optString("mac").ifBlank { json.optString("serialno") },
            )
        }
        return CcapiIdentity("", "", "", "")
    }

    fun close() {
        runCatching { channel?.close() }
        channel = null
        operations.clear()
    }

    private fun parseDiscovery(json: JSONObject, source: String) {
        val found = linkedSetOf<String>()
        // 形状一："api": ["/ccapi/ver100/xxx", ...]
        json.optJSONArray("api")?.let { array ->
            for (index in 0 until array.length()) {
                extractVersion(array.optString(index))?.let(found::add)
            }
        }
        // 形状二：顶层键就是版本号，值是 {path, get/put/post/patch/delete} 的操作表
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (!VERSION_PATTERN.matches(key)) continue
            found.add(key)
            recordOperations(key, json.optJSONArray(key))
        }
        json.optString("version").takeIf { VERSION_PATTERN.matches(it) }?.let(found::add)
        if (found.isEmpty()) return

        versions = found.sortedByDescending { versionNumber(it) }
        prefix = versions.firstOrNull { it == "ver100" }?.let { "/ccapi/$it" }
            ?: "/ccapi/${versions.first()}"
        discoverySource = source
    }

    var discoverySource: String = ""
        private set

    private fun recordOperations(version: String, entries: JSONArray?) {
        if (entries == null) return
        for (index in 0 until entries.length()) {
            val entry = entries.optJSONObject(index) ?: continue
            val raw = entry.optString("path").ifBlank { entry.optString("url") }
            if (raw.isBlank() || ".." in raw || '\r' in raw || '\n' in raw) continue
            val path = raw.substringBefore('?').let {
                if (it.startsWith("/ccapi/")) it else "/ccapi/$version/${it.trimStart('/')}"
            }
            HTTP_METHODS.forEach { method ->
                if (entry.optBoolean(method.lowercase())) operations.add(CcapiOperation(method, path))
            }
        }
    }

    // ---- 操作查找（advertise 门禁的唯一入口）------------------------------------

    fun supports(method: String, suffix: String): Boolean = find(method, suffix) != null

    /** 同后缀多个版本时报出的操作里，优先当前前缀，其次版本号最高的（上游同款规则）。 */
    fun find(method: String, suffix: String): CcapiOperation? {
        val matching = operations.filter { it.method == method && it.path.endsWith(suffix) }
        return matching.firstOrNull { it.path.startsWith(prefix) }
            ?: matching.maxByOrNull { versionOf(it.path) }
    }

    /** 只给路径的查找，用于 GET 之后要顺着同一前缀拼写入口的情况。 */
    private fun pathOf(method: String, suffix: String): String? = find(method, suffix)?.path

    private fun require(method: String, suffix: String): CcapiOperation =
        find(method, suffix)
            ?: throw CanonHttpException(0, "机身没自报 $method $suffix，已跳过")

    private fun http(): CanonHttpChannel =
        channel ?: throw CanonHttpException(0, "无线还没连上")

    // ---- 只读信息 --------------------------------------------------------------

    fun readStatus(): List<Pair<String, String>> {
        val json = runCatching { http().request("GET", require("GET", "/status").path).json() }.getOrNull()
            ?: return emptyList()
        return json.flatten("·")
    }

    fun readDeviceHealth(): List<Pair<String, String>> {
        val out = linkedMapOf<String, String>()
        HEALTH_SUFFIXES.forEach { (label, suffix) ->
            val path = pathOf("GET", suffix) ?: return@forEach
            val json = runCatching { http().request("GET", path).json() }.getOrNull() ?: return@forEach
            json.flatten("·").forEach { (key, value) -> out["$label·$key"] = value }
        }
        return out.toList()
    }

    // ---- 参数表 ---------------------------------------------------------------

    /**
     * 汇总机身自报的全部可控项：先读 /shooting/settings 的聚合表，再补 /functions 下逐个端点。
     * 可写判定只看机身有没有同路径的 PUT，不看描述位——这条口径和尼康、USB 侧一致。
     */
    fun readControls(): List<CcapiControl> {
        val collected = LinkedHashMap<String, CcapiControl>()

        operations.filter { it.method == "GET" && it.path.endsWith("/shooting/settings") }
            .sortedByDescending { versionOf(it.path) }
            .forEach { read ->
                val json = runCatching { http().request("GET", read.path).json() }.getOrNull() ?: return@forEach
                val base = read.path.removeSuffix("/shooting/settings")
                json.keys().forEach { key ->
                    val setting = json.optJSONObject(key) ?: return@forEach
                    collected.putIfAbsent(
                        key,
                        buildControl(key, base, setting, "$base/shooting/settings/$key"),
                    )
                }
            }

        // 聚合表没覆盖到的单项端点，机身也可能单独报出来，一并收进来。
        operations.filter { it.method == "GET" && "/shooting/settings/" in it.path }
            .sortedByDescending { versionOf(it.path) }
            .forEach { read ->
                // 单项端点可能带层级（…/settings/soundrecording/level），整段留作键名，别只取最后一段
                val key = read.path.substringAfter("/shooting/settings/", "").replace('/', '.').ifBlank {
                    read.path.substringAfterLast('/')
                }
                if (collected.containsKey(key)) return@forEach
                val json = runCatching { http().request("GET", read.path).json() }.getOrNull() ?: return@forEach
                val node = json.optJSONObject(key) ?: json
                collected[key] = buildControl(key, read.path.removeSuffix("/$key"), node, read.path)
            }

        FUNCTION_ENDPOINTS.forEach { (key, label, group, suffix) ->
            val read = pathOf("GET", suffix) ?: return@forEach
            val json = runCatching { http().request("GET", read).json() }.getOrNull() ?: return@forEach
            collected[key] = CcapiControl(
                key = key,
                title = label,
                group = group,
                values = json.abilityValues(),
                current = json.currentText(),
                writable = find("PUT", suffix) != null,
                putPath = pathOf("PUT", suffix),
            )
        }

        return collected.values.sortedWith(compareBy({ GROUP_ORDER.indexOf(it.group).let { i -> if (i < 0) 99 else i } }, { it.title }))
    }

    private fun buildControl(key: String, base: String, setting: JSONObject, settingPath: String): CcapiControl {
        val label = CanonCcapiLabels.of(key)
        val writable = find("PUT", settingPath.removePrefix(base)) != null ||
            operations.any { it.method == "PUT" && it.path == settingPath }
        return CcapiControl(
            key = key,
            title = label.title,
            group = label.group,
            values = setting.abilityValues(),
            current = setting.currentText(),
            writable = writable,
            putPath = settingPath.takeIf { writable },
        )
    }

    /** 机身自报的 ability 数组就是合法取值，写之前先在界面里限定，避免把乱值发下去。 */
    fun writeControl(control: CcapiControl, value: String) {
        val path = control.putPath ?: throw CanonHttpException(0, "「${control.title}」机身没给写入口")
        if (control.values.isNotEmpty() && value !in control.values) {
            throw CanonHttpException(0, "「${control.title}」的值 $value 不在机身自报清单里")
        }
        val response = http().request("PUT", path, JSONObject().put("value", value).toString().toByteArray())
        if (!response.isSuccessful) throw CanonHttpException(response.status, "写入被拒：HTTP ${response.status}")
    }

    // ---- 拍摄动作 -------------------------------------------------------------

    /**
     * 单拍：机身报了 /shooting/control/shutterbutton 就直接按一次；
     * 只报 manual 的，按上游写法拆成 full_press + release 两拍，中间留 250ms。
     */
    fun capture(af: Boolean = true) {
        find("POST", "/shooting/control/shutterbutton")?.let { direct ->
            send(direct, JSONObject().put("af", af))
            return
        }
        val manual = require("POST", "/shooting/control/shutterbutton/manual")
        send(manual, JSONObject().put("af", af).put("action", "full_press"))
        TimeUnit.MILLISECONDS.sleep(250L)
        send(manual, JSONObject().put("af", false).put("action", "release"))
    }

    fun shutterPress() {
        val op = require("POST", "/shooting/control/shutterbutton/manual")
        send(op, JSONObject().put("af", true).put("action", "half_press"))
    }

    fun shutterRelease() {
        val op = require("POST", "/shooting/control/shutterbutton/manual")
        send(op, JSONObject().put("af", false).put("action", "release"))
    }

    fun bulbStart() {
        val op = require("POST", "/shooting/control/shutterbutton/manual")
        send(op, JSONObject().put("af", false).put("action", "full_press"))
    }

    fun bulbStop() {
        val op = require("POST", "/shooting/control/shutterbutton/manual")
        send(op, JSONObject().put("af", false).put("action", "release"))
    }

    fun autoFocus() {
        val op = require("POST", "/shooting/control/af")
        send(op, JSONObject().put("action", "start"))
        TimeUnit.MILLISECONDS.sleep(AUTOFOCUS_HOLD_MILLIS)
        runCatching { send(op, JSONObject().put("action", "stop")) }
    }

    /** 上游把方向与档位拼成一个值，例如 near1 / far3。 */
    fun driveFocus(near: Boolean, step: Int) {
        val op = require("POST", "/shooting/control/drivefocus")
        val value = (if (near) "near" else "far") + step.coerceIn(1, 3)
        send(op, JSONObject().put("value", value))
    }

    /**
     * 点对焦：真机分支的请求体是 **positionx / positiony**（上游 CcapiClient L2078-2080），
     * r57 这里写成了 x / y——那是上游模拟器分支的字段名，机身会当无效参数。
     */
    fun tapFocus(x: Int, y: Int) {
        val op = require("PUT", "/shooting/liveview/afframeposition")
        send(op, JSONObject().put("positionx", x).put("positiony", y))
    }

    fun clickWhiteBalance(x: Int, y: Int) {
        val op = require("POST", "/shooting/liveview/clickwb")
        send(op, JSONObject().put("positionx", x).put("positiony", y))
    }

    /**
     * 点对焦与点白平衡的可用条件（照上游 supportsCoordinateTapFocus L2503-2511）：
     * 机身既要报出这条控制操作，也要报出**详细取景**（flipdetail），并且取景本身有可用路子。
     */
    fun supportsCoordinateTap(): Boolean =
        find("PUT", "/shooting/liveview/afframeposition") != null &&
            find("GET", "/shooting/liveview/flipdetail") != null &&
            (find("GET", "/shooting/liveview/multipart") != null || find("POST", "/shooting/liveview") != null)

    fun supportsCoordinateClickWb(): Boolean =
        find("POST", "/shooting/liveview/clickwb") != null &&
            find("GET", "/shooting/liveview/flipdetail") != null &&
            (find("GET", "/shooting/liveview/multipart") != null || find("POST", "/shooting/liveview") != null)

    /**
     * 取景帧的坐标几何：GET flipdetail?kind=both 回来的是佳能的二进制包（不是 HTTP multipart），
     * 每个包 7 字节头（0xFF 0x00、类型、4 字节大端长度）+ 数据 + 2 字节 0xFF 0xFF 尾；
     * 类型 0x01 的 info 包里带 image.positionx/positiony/positionwidth/positionheight。
     * 上游就是用它把归一化坐标换成机身坐标（L4246-4268），所以这里不拿 JPEG 尺寸猜。
     */
    fun detailedFrameGeometry(): CcapiFrameGeometry? {
        val op = find("GET", "/shooting/liveview/flipdetail") ?: return null
        cachedGeometry?.let { return it }
        val response = runCatching {
            http().request("GET", "${op.path}?kind=both", accept = "image/jpeg,image/*,*/*")
        }.getOrNull() ?: return null
        if (!response.isSuccessful) return null
        val geometry = parseDetailedLiveView(response.body)
        if (geometry != null) cachedGeometry = geometry
        return geometry
    }

    /** 归一化坐标（0.0~1.0）→ 机身取景坐标；没有几何就返回 null，由上层明确报缺，不发猜值。 */
    fun cameraPosition(normalizedX: Double, normalizedY: Double): Pair<Int, Int>? {
        if (!normalizedX.isFinite() || !normalizedY.isFinite()) return null
        if (normalizedX !in 0.0..1.0 || normalizedY !in 0.0..1.0) return null
        val geometry = detailedFrameGeometry() ?: return null
        return geometry.cameraPosition(normalizedX, normalizedY)
    }

    private fun parseDetailedLiveView(payload: ByteArray): CcapiFrameGeometry? {
        var offset = 0
        var geometry: CcapiFrameGeometry? = null
        val overhead = DETAIL_HEADER_BYTES + DETAIL_FOOTER_BYTES
        while (offset + overhead <= payload.size) {
            if (payload[offset].toInt() and 0xFF != 0xFF || payload[offset + 1].toInt() and 0xFF != 0x00) break
            val type = payload[offset + 2].toInt() and 0xFF
            val size = (payload[offset + 3].toInt() and 0xFF) shl 24 or
                (payload[offset + 4].toInt() and 0xFF) shl 16 or
                (payload[offset + 5].toInt() and 0xFF) shl 8 or
                (payload[offset + 6].toInt() and 0xFF)
            if (size < 0 || size > MAX_DETAIL_SCAN_BYTES) break
            val dataStart = offset + DETAIL_HEADER_BYTES
            val dataEnd = dataStart + size
            if (dataEnd + DETAIL_FOOTER_BYTES > payload.size) break
            if (payload[dataEnd].toInt() and 0xFF != 0xFF || payload[dataEnd + 1].toInt() and 0xFF != 0xFF) break
            if (type == DETAIL_TYPE_INFO && size in 1..MAX_DETAIL_INFO_BYTES) {
                val text = String(payload.copyOfRange(dataStart, dataEnd), StandardCharsets.UTF_8)
                geometry = runCatching { findGeometry(JSONObject(text)) }.getOrNull() ?: geometry
            }
            offset = dataEnd + DETAIL_FOOTER_BYTES
        }
        return geometry
    }

    /** 上游是递归找带这四个键的 image 节点（L4214-4241），层级各机型不一样，不能只查顶层。 */
    private fun findGeometry(node: JSONObject): CcapiFrameGeometry? {
        node.optJSONObject("image")?.let { image ->
            val keys = listOf("positionx", "positiony", "positionwidth", "positionheight")
            if (keys.all(image::has)) {
                val width = image.optInt("positionwidth")
                val height = image.optInt("positionheight")
                if (width > 0 && height > 0) {
                    return CcapiFrameGeometry(
                        positionX = image.optInt("positionx"),
                        positionY = image.optInt("positiony"),
                        width = width,
                        height = height,
                    )
                }
            }
        }
        val keys = node.keys()
        while (keys.hasNext()) {
            val child = node.optJSONObject(keys.next()) ?: continue
            findGeometry(child)?.let { return it }
        }
        return null
    }

    fun syncClock(rfc1123: String, daylight: Boolean) {
        val op = require("PUT", "/functions/datetime")
        send(op, JSONObject().put("datetime", rfc1123).put("dst", daylight))
    }

    fun sensorCleaning() {
        val op = require("POST", "/functions/sensorcleaning")
        send(op, JSONObject())
    }

    fun setMovieMode(on: Boolean) {
        val op = find("POST", MOVIE_MODE_SUFFIX) ?: require("PUT", MOVIE_MODE_SUFFIX)
        send(op, JSONObject().put("value", if (on) "on" else "off"))
    }

    // ---- 取景 ----------------------------------------------------------------

    /** multipart 与 JPEG 轮询两路，按机身自报择优；都没有就明确报缺。 */
    fun liveViewPlan(): CanonLiveViewPlan {
        val multipart = find("GET", "/shooting/liveview/multipart") ?: null
        val start = find("POST", "/shooting/liveview")
        if (multipart != null && start != null) {
            return CanonLiveViewPlan(
                kind = CanonLiveViewKind.MULTIPART,
                start = start,
                stop = find("DELETE", "/shooting/liveview") ?: start,
                frame = multipart,
                polling = pollingFrames(),
            )
        }
        val frames = pollingFrames()
        if (frames.isEmpty() || start == null) {
            throw CanonHttpException(0, "机身没自报可用的取景操作（multipart 或 flip 轮询）")
        }
        return CanonLiveViewPlan(
            kind = CanonLiveViewKind.POLLING,
            start = start,
            stop = find("DELETE", "/shooting/liveview") ?: start,
            frame = frames.first(),
            polling = frames,
        )
    }

    private fun pollingFrames(): List<CcapiOperation> = buildList {
        find("GET", "/shooting/liveview/flipdetail")?.let { add(it.copy(path = "${it.path}?kind=image")) }
        find("GET", "/shooting/liveview/flip")?.let { add(it) }
        find("GET", "/shooting/liveview")?.let { add(it) }
    }

    fun startLiveView(plan: CanonLiveViewPlan) {
        // 上游实测：general POST 的文档载荷是 liveviewsize=off / cameradisplay=on，
        // 这里只在机身报了 flip 轮询时才带尺寸，避免自造参数。
        val payload = JSONObject().put("cameradisplay", "on").put("liveviewsize", "medium")
        cachedGeometry = null
        send(plan.start, payload)
    }

    fun stopLiveView(plan: CanonLiveViewPlan) {
        cachedGeometry = null
        runCatching {
            if (plan.stop.method == "DELETE") {
                http().request("DELETE", plan.stop.path)
            } else {
                send(plan.stop, JSONObject().put("cameradisplay", "off").put("liveviewsize", "off"))
            }
        }
    }

    /** 轮询模式取一帧；机身可能把取景图放 200 + image/jpeg，非 200 一律当没帧。 */
    fun pollFrame(plan: CanonLiveViewPlan): ByteArray? {
        plan.polling.forEach { op ->
            val response = runCatching { http().request("GET", op.path, accept = "image/jpeg") }.getOrNull()
                ?: return@forEach
            if (response.isSuccessful && response.body.isNotEmpty() &&
                response.body.size > 4 &&
                response.body[0] == 0xFF.toByte() && response.body[1] == 0xD8.toByte()
            ) {
                return response.body
            }
        }
        return null
    }

    /** multipart 打开一条持续流，交给上层逐帧消费。 */
    fun openLiveViewStream(plan: CanonLiveViewPlan): CanonMultipartStream {
        val stream = http().openStream("GET", plan.frame.path, accept = "multipart/x-mixed-replace, image/jpeg")
        return try {
            CanonMultipartStream(stream)
        } catch (e: Exception) {
            stream.close()
            throw e
        }
    }

    // ---- 机身存储卡 ------------------------------------------------------------

    /**
     * /contents 是一棵目录树：根路径报出来的每一项，要么是文件路径要么是子目录，
     * 上游按 kind=number 分页遍历。这里做有界广度遍历，先把框架跑通再谈翻页。
     *
     * [newestFirst] 走机身自己的排序参数（上游 L3237 用 `&order=desc`，机身回 400 就永久退回默认顺序），
     * 不在本地按文件名猜新旧。
     */
    fun listMedia(maximumItems: Int = 240, newestFirst: Boolean = true): List<CcapiMedia> {
        val root = pathOf("GET", "/contents")
            ?: throw CanonHttpException(0, "机身没自报 /contents，无线侧读不了卡")
        val pending = ArrayDeque<String>()
        val seen = linkedSetOf(root)
        val files = linkedMapOf<String, CcapiMedia>()
        pending.add(root)
        var requests = 0
        var descAccepted: Boolean? = null
        while (pending.isNotEmpty() && files.size < maximumItems && requests < MAX_CONTENT_REQUESTS) {
            val container = pending.removeFirst()
            requests++
            val wantDesc = newestFirst && descendingOrderSupported != false
            // 分页查询失败时退回整目录读取；两条路都不通就跳过这一层，不中断整轮遍历
            val json = runCatching { http().request("GET", "$container?kind=number&order=desc").json() }
                .onSuccess { if (wantDesc) descAccepted = true }
                .getOrElse {
                    if (wantDesc) descendingOrderSupported = false
                    runCatching { http().request("GET", "$container?kind=number").json() }
                        .getOrElse { runCatching { http().request("GET", container).json() }.getOrNull() }
                }
                ?: continue
            val array = json.optJSONArray("path") ?: continue
            for (index in 0 until array.length()) {
                val raw = array.optString(index).substringBefore('?')
                if (raw.isBlank() || !raw.startsWith("/ccapi/")) continue
                if (MEDIA_EXTENSIONS.any { raw.lowercase(Locale.ROOT).endsWith(it) }) {
                    files[raw] = CcapiMedia(raw, raw.substringAfterLast('/'), false)
                } else if (raw !in seen) {
                    seen.add(raw)
                    pending.add(raw)
                    files[raw] = CcapiMedia(raw, raw.substringAfterLast('/'), true)
                }
            }
        }
        return files.values.toList()
    }

    fun download(item: CcapiMedia): ByteArray {
        val response = http().request("GET", item.path, accept = "*/*")
        if (!response.isSuccessful) throw CanonHttpException(response.status, "取回失败：HTTP ${response.status}")
        return response.body
    }

    /**
     * 单条目缩略图：上游走的是同一个 contents 操作加 `?kind=thumbnail`（L1630-1638、L1799-1846），
     * 上限 8 MiB，并且要校验回来的确实是图片——机身有时会对不认识的 query 回一段 JSON 文本。
     */
    fun thumbnail(item: CcapiMedia): ByteArray {
        val response = runCatching {
            http().request("GET", "${item.path}?kind=thumbnail", accept = "image/*,application/octet-stream;q=0.5")
        }.getOrNull() ?: return ByteArray(0)
        if (!response.isSuccessful) return ByteArray(0)
        val bytes = response.body
        if (bytes.isEmpty() || bytes.size > MAX_THUMBNAIL_BYTES) return ByteArray(0)
        // JPEG 才有 SOI；不是图片就当没有，界面留空而不是贴一段乱码
        if (bytes.size < 4 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte()) return ByteArray(0)
        return bytes
    }

    /** 单条目信息（大小与拍摄时间）：上游用 `?kind=info`，字段 filesize / lastmodifieddate。 */
    fun mediaInfo(item: CcapiMedia): Pair<String, String> {
        val response = runCatching { http().request("GET", "${item.path}?kind=info") }.getOrNull()
            ?: return "" to ""
        if (!response.isSuccessful) return "" to ""
        val json = runCatching { response.json() }.getOrNull() ?: return "" to ""
        val size = json.optLong("filesize", 0L).takeIf { it > 0L } ?: 0L
        val time = json.optString("lastmodifieddate").ifBlank { json.optString("capturetime") }
        return sizeText(size) to time
    }

    fun delete(item: CcapiMedia) {
        // 必须精确匹配整条路径：只按文件名做后缀匹配会命中同名条目，误删别的卡内文件。
        if (operations.none { it.method == "DELETE" && it.path == item.path }) {
            throw CanonHttpException(0, "机身没自报这条文件的删除操作，无线侧不代删")
        }
        val response = http().request("DELETE", item.path)
        if (!response.isSuccessful) throw CanonHttpException(response.status, "删除被拒：HTTP ${response.status}")
    }

    // ---- 内部 ---------------------------------------------------------------

    private fun send(op: CcapiOperation, payload: JSONObject) {
        val response = http().request(op.method, op.path, payload.toString().toByteArray())
        if (!response.isSuccessful) {
            throw CanonHttpException(response.status, "机身回 HTTP ${response.status}（${op.method} ${op.path}）")
        }
    }

    private fun extractVersion(path: String): String? =
        Regex("/ccapi/(ver\\d+)(/|$)").find(path)?.groupValues?.get(1)

    private fun versionOf(path: String): Int =
        Regex("/ccapi/(ver\\d+)").find(path)?.groupValues?.get(1)?.let(::versionNumber) ?: 0

    private fun versionNumber(version: String): Int = version.filter(Char::isDigit).toIntOrNull() ?: 0

    private fun sizeText(bytes: Long): String = when {
        bytes <= 0L -> ""
        bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
        bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun JSONObject.flatten(separator: String): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        keys().forEach { key ->
            val value = opt(key)
            when {
                value is JSONObject -> out.addAll(value.flatten("$separator$key"))
                value is JSONArray -> out.add(key to (0 until value.length()).joinToString(",") { value.optString(it) })
                value != null && value != JSONObject.NULL -> out.add(key to value.toString())
            }
        }
        return out
    }

    private fun JSONObject.abilityValues(): List<String> {
        optJSONArray("ability")?.let { array ->
            return (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
        }
        // 结构化项（画质、白平衡偏移）的 ability 是对象，字段级清单由调用方另取。
        optJSONObject("ability")?.let { ability ->
            return ability.keys().asSequence().toList()
        }
        return emptyList()
    }

    private fun JSONObject.currentText(): String {
        val value = opt("value") ?: return ""
        return when (value) {
            is JSONObject -> value.keys().asSequence().joinToString("/") { "$it=${value.opt(it)}" }
            is JSONArray -> (0 until value.length()).joinToString(",") { value.optString(it) }
            else -> value.toString()
        }
    }

    companion object {
        const val DEFAULT_PORT = 8080
        const val DEFAULT_IP = "192.168.1.2"

        private val DEV_LIST_CANDIDATES = listOf(
            "/ccapi/ver140/topurlfordev",
            "/ccapi/ver130/topurlfordev",
            "/ccapi/ver120/topurlfordev",
            "/ccapi/ver110/topurlfordev",
            "/ccapi/ver100/topurlfordev",
        )
        private val HTTP_METHODS = listOf("GET", "PUT", "POST", "PATCH", "DELETE")
        private val VERSION_PATTERN = Regex("ver\\d+")
        private const val MOVIE_MODE_SUFFIX = "/shooting/control/moviemode"
        private const val AUTOFOCUS_HOLD_MILLIS = 350L
        private const val MAX_CONTENT_REQUESTS = 40

        // 佳能在 flipdetail?kind=both 里的二进制分包：7 字节头（0xFF 0x00 + 类型 + 4 字节大端长度）
        // + 数据 + 2 字节 0xFF 0xFF 尾；类型 0x00 是图像，0x01 是 info JSON。取自上游同名常量。
        private const val DETAIL_HEADER_BYTES = 7
        private const val DETAIL_FOOTER_BYTES = 2
        private const val DETAIL_TYPE_INFO = 0x01
        private const val MAX_DETAIL_SCAN_BYTES = 16 * 1024 * 1024
        private const val MAX_DETAIL_INFO_BYTES = 1024 * 1024

        /** 缩略图上限：机身给的 kind=thumbnail 一般很小，超了就是回错东西，宁可不显示。 */
        private const val MAX_THUMBNAIL_BYTES = 8 * 1024 * 1024
        private val MEDIA_EXTENSIONS = listOf(".jpg", ".jpeg", ".cr2", ".cr3", ".thm", ".mp4", ".mov", ".wav")
        private val HEALTH_SUFFIXES = listOf(
            "电池" to "/devicestatus/battery",
            "镜头" to "/devicestatus/lens",
            "存储" to "/devicestatus/storage",
            "温度" to "/devicestatus/temperature",
            "当前存储" to "/devicestatus/currentstorage",
            "可拍张数" to "/shooting/information/recordable",
        )
        private val GROUP_ORDER = listOf("曝光", "对焦", "色彩", "画质", "取景与视频", "存储与文件", "电源与时钟", "机身自报的其它项")

        /** /functions 下的独立端点。 */
        private val FUNCTION_ENDPOINTS = listOf(
            FunctionEndpoint("cardselectionstillimage", "照片存储卡", "存储与文件", "/functions/cardselection/stillimage"),
            FunctionEndpoint("cardselectionmovie", "视频存储卡", "存储与文件", "/functions/cardselection/movie"),
            FunctionEndpoint("directoryselection", "拍摄目录", "存储与文件", "/functions/directory/directoryselection"),
            FunctionEndpoint("autopoweroff", "自动关机", "电源与时钟", "/functions/autopoweroff"),
            FunctionEndpoint("displayoff", "自动熄屏", "电源与时钟", "/functions/displayoff"),
            FunctionEndpoint("beep", "提示音", "电源与时钟", "/functions/beep"),
            FunctionEndpoint("datetime", "机身日期时间", "电源与时钟", "/functions/datetime"),
            FunctionEndpoint("filenamestills", "照片文件命名", "存储与文件", "/functions/filename/stills/filename"),
            FunctionEndpoint("filenamemoviesclip", "视频片段编号", "存储与文件", "/functions/filename/movies/clipnum"),
            FunctionEndpoint("filenamemoviesindex", "视频文件编号", "存储与文件", "/functions/filename/movies/index"),
        )
    }
}

private data class FunctionEndpoint(
    val key: String,
    val label: String,
    val group: String,
    val suffix: String,
)

data class CcapiIdentity(
    val manufacturer: String,
    val model: String,
    val firmware: String,
    val serial: String,
) {
    val label: String get() = listOf(manufacturer, model, firmware).filter { it.isNotBlank() }.joinToString(" ")
}

enum class CanonLiveViewKind { MULTIPART, POLLING }

data class CanonLiveViewPlan(
    val kind: CanonLiveViewKind,
    val start: CcapiOperation,
    val stop: CcapiOperation,
    val frame: CcapiOperation,
    val polling: List<CcapiOperation>,
)

/**
 * multipart/x-mixed-replace 的 JPEG 帧读取，安全上限与帧校验照上游。
 * 边界从 Content-Type 里取，逐段读头、按 Content-Length 取体，并校验 SOI/EOI。
 */
class CanonMultipartStream(
    private val stream: CanonHttpStream,
) {
    private val boundary: String = parseBoundary(stream.contentType)
    private val delimiter = "--$boundary"
    private val closingDelimiter = "$delimiter--"

    fun nextFrame(): ByteArray? {
        while (true) {
            val line = readLine() ?: return null
            if (line == closingDelimiter) return null
            if (line != delimiter) continue
            break
        }
        var length = -1L
        var type = ""
        while (true) {
            val header = readLine() ?: return null
            if (header.isEmpty()) break
            val split = header.indexOf(':')
            if (split <= 0) continue
            val name = header.substring(0, split).trim().lowercase(Locale.ROOT)
            val value = header.substring(split + 1).trim()
            when (name) {
                "content-length" -> length = value.toLongOrNull() ?: -1L
                "content-type" -> type = value
            }
        }
        if (length !in 1..MAX_FRAME_BYTES) return null
        if (!type.substringBefore(';').trim().equals("image/jpeg", ignoreCase = true)) {
            readExactly(length.toInt())
            return null
        }
        val frame = readExactly(length.toInt())
        if (frame.size < 4 || frame[0] != 0xFF.toByte() || frame[1] != 0xD8.toByte() ||
            frame[frame.lastIndex - 1] != 0xFF.toByte() || frame[frame.lastIndex] != 0xD9.toByte()
        ) {
            return null
        }
        return frame
    }

    fun close() = stream.close()

    private fun readLine(): String? {
        val bytes = ByteArrayOutputStream(64)
        while (true) {
            val value = try {
                stream.input.read()
            } catch (e: Exception) {
                return null
            }
            if (value < 0) return if (bytes.size() == 0) null else bytes.toString("ISO-8859-1")
            if (value == '\n'.code) break
            if (bytes.size() >= MAX_LINE_BYTES) return null
            if (value != '\r'.code) bytes.write(value)
        }
        return bytes.toString("ISO-8859-1")
    }

    private fun readExactly(length: Int): ByteArray {
        val data = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val count = stream.input.read(data, offset, length - offset)
            if (count < 0) break
            offset += count
        }
        return if (offset == length) data else ByteArray(0)
    }

    companion object {
        private const val MAX_FRAME_BYTES = 12L * 1024 * 1024
        private const val MAX_LINE_BYTES = 8 * 1024

        private fun parseBoundary(contentType: String): String {
            val raw = contentType.split(';').drop(1).firstNotNullOfOrNull { part ->
                val name = part.substringBefore('=', "").trim()
                if (!name.equals("boundary", ignoreCase = true)) null
                else part.substringAfter('=', "").trim().trim('"').removePrefix("--")
            }.orEmpty()
            if (raw.isBlank() || raw.length > 200) {
                throw CanonHttpException(0, "取景流的 boundary 无效")
            }
            return raw
        }
    }
}
