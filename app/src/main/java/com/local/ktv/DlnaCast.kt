package com.local.ktv

import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.util.Collections
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 零依赖 DLNA 投屏：SSDP 发现局域网 MediaRenderer 设备，SOAP 控制播放，
 * 并在手机本地起 HTTP 服务把歌曲文件流给电视拉取。
 */
object DlnaCast {

    data class CastDevice(
        val friendlyName: String,
        val avTransportControlUrl: String,
        val location: String,
    )

    fun interface SoapCallback {
        fun onResult(ok: Boolean, response: String?)
    }

    private val io = Executors.newCachedThreadPool { r ->
        Thread(r).apply { isDaemon = true; name = "dlna-cast" }
    }

    /** 已绑定的 Wi-Fi 网络（SSDP 搜索时确定），后续 HTTP 请求均走此网络。 */
    @Volatile private var activeNetwork: android.net.Network? = null

    /** 手机在局域网内的 IPv4 地址（投屏流 URL 用）。 */
    fun localIpv4(): String? {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            for (ni in Collections.list(interfaces)) {
                if (!ni.isUp || ni.isLoopback) continue
                for (addr in Collections.list(ni.inetAddresses)) {
                    if (addr is java.net.Inet4Address && !addr.isLoopbackAddress &&
                        addr.isSiteLocalAddress
                    ) return addr.hostAddress
                }
            }
            null
        }.getOrNull()
    }

    /** 诊断日志：华为等设备系统 logcat 加密抓不到明文，关键节点写入文件便于远程排查。 */
    fun debugLog(context: android.content.Context, msg: String) {
        runCatching {
            android.util.Log.d("DlnaCast", msg)
            val dir = java.io.File(context.getExternalFilesDir(null), "logs")
            dir.mkdirs()
            java.io.File(dir, "cast-debug.txt").appendText(
                java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.ROOT)
                    .format(java.util.Date()) + "  " + msg + "\n"
            )
        }
    }

    /** SSDP 搜索 MediaRenderer，解析设备描述后回调设备列表。
     *  关键点1：必须持有 Wi-Fi 组播锁，否则省电策略过滤组播报文。
     *  关键点2：Wi-Fi 与移动数据同开时系统默认网络可能是蜂窝，组播会发错网络——
     *  必须把 socket 绑定到 Wi-Fi 网络（所有成熟投屏 SDK 的做法）。
     *  关键点3（DLNA 避坑）：MX 决定设备随机延迟上限（0~MX 秒响应），收包窗口
     *  必须 ≥ MX+余量，窗口太短 = 时好时坏搜不到。
     *  关键点4：设备描述 XML 与 SOAP 控制也必须绑定 Wi-Fi 网络，否则
     *  Wi-Fi+流量同开时 HTTP 走蜂窝拉不到内网地址（搜到也解析失败）。
     *  关键点5：双通道收包——M-SEARCH 单播响应 + NOTIFY ssdp:alive 组播广播，
     *  部分设备对 M-SEARCH 响应有 bug 但 NOTIFY 正常。 */
    fun discover(context: android.content.Context, timeoutMs: Long, onDone: (List<CastDevice>) -> Unit) {
        io.execute {
            val found = LinkedHashMap<String, CastDevice>()
            val locations = LinkedHashSet<String>()
            var lock: android.net.wifi.WifiManager.MulticastLock? = null
            var wifiLock: android.net.wifi.WifiManager.WifiLock? = null
            var notifySock: MulticastSocket? = null
            var sent = 0
            var received = 0
            var boundToWifi = false
            runCatching {
                val app = context.applicationContext
                val wifi = app.getSystemService(android.content.Context.WIFI_SERVICE)
                        as? android.net.wifi.WifiManager
                lock = wifi?.createMulticastLock("maidong-dlna-cast")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
                // Wi-Fi 高性能锁：部分华为/EMUI 机型省电策略下 Wi-Fi 低功耗会丢组播
                wifiLock = wifi?.createWifiLock(
                    android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "maidong-dlna-wifi"
                )?.apply { setReferenceCounted(false); acquire() }
                // 找 Wi-Fi 网络（组播出口 + 后续所有 HTTP 请求出口）
                val cm = app.getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
                        as? android.net.ConnectivityManager
                var wifiNet: android.net.Network? = null
                cm?.allNetworks?.forEach { net ->
                    val caps = runCatching { cm.getNetworkCapabilities(net) }.getOrNull()
                    if (caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true) {
                        wifiNet = net
                        return@forEach
                    }
                }
                activeNetwork = wifiNet
                val socket = DatagramSocket()
                socket.soTimeout = 2000
                socket.broadcast = true
                if (android.os.Build.VERSION.SDK_INT >= 22 && wifiNet != null) {
                    // Network.bindSocket(DatagramSocket) 为 API 22+
                    boundToWifi = runCatching { wifiNet.bindSocket(socket) }.isSuccess
                }
                // 通道2：监听设备 ssdp:alive NOTIFY 组播广播（239.255.255.250:1900）
                notifySock = runCatching {
                    MulticastSocket(1900).apply {
                        soTimeout = 300
                        if (android.os.Build.VERSION.SDK_INT >= 22 && wifiNet != null) {
                            runCatching { wifiNet.bindSocket(this) }
                        }
                        joinGroup(InetAddress.getByName("239.255.255.250"))
                    }
                }.getOrNull()
                debugLog(
                    app,
                    "discover start lock=${lock != null} wifiLock=${wifiLock != null} " +
                        "wifiNet=${wifiNet != null} boundWifi=$boundToWifi notify=${notifySock != null}"
                )
                // 全部搜索目标连发（每个 2 次提高组播穿透率），随后统一开窗收包
                val targets = listOf(
                    "urn:schemas-upnp-org:device:MediaRenderer:1",
                    "ssdp:all",
                    "upnp:rootdevice",
                    "urn:schemas-upnp-org:device:MediaRenderer:2",
                )
                val group = InetAddress.getByName("239.255.255.250")
                val sendStart = System.currentTimeMillis()
                for (st in targets) {
                    repeat(2) { idx ->
                        val search = (
                            "M-SEARCH * HTTP/1.1\r\n" +
                                "HOST: 239.255.255.250:1900\r\n" +
                                "MAN: \"ssdp:discover\"\r\n" +
                                "MX: 3\r\n" +
                                "ST: $st\r\n\r\n"
                            ).toByteArray(Charsets.UTF_8)
                        if (runCatching { socket.send(DatagramPacket(search, search.size, group, 1900)) }.isSuccess) {
                            sent++
                        }
                        if (idx == 0) runCatching { Thread.sleep(200) }
                    }
                }
                // 通道3：单播网段扫描——彻底绕开华为等机型的组播节流
                // （普通 UDP 单播不被省电策略过滤；实测电视收到 M-SEARCH 立即回 200 OK）
                val myIp = localIpv4()
                if (myIp != null) {
                    val prefix = myIp.substringBeforeLast('.')
                    var unicastSent = 0
                    for (i in 1..254) {
                        val ip = "$prefix.$i"
                        if (ip == myIp) continue
                        val search = (
                            "M-SEARCH * HTTP/1.1\r\n" +
                                "HOST: $ip:1900\r\n" +
                                "MAN: \"ssdp:discover\"\r\n" +
                                "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n"
                            ).toByteArray(Charsets.UTF_8)
                        if (runCatching { socket.send(DatagramPacket(search, search.size, InetAddress.getByName(ip), 1900)) }.isSuccess) {
                            unicastSent++
                            sent++
                        }
                    }
                    debugLog(app, "unicast scan sent=$unicastSent prefix=$prefix")
                }
                // 统一收包窗口：MX=3 → 设备最迟约 3 秒响应，窗口 ≥ 5 秒
                val windowEnd = sendStart + (timeoutMs - 2500)
                while (System.currentTimeMillis() < windowEnd) {
                    val packet = DatagramPacket(ByteArray(4096), 4096)
                    if (runCatching { socket.receive(packet) }.isSuccess) {
                        received++
                        val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        debugLog(app, "pkt[$received] " + oneline(text))
                        collectLocation(text, locations)
                    }
                    notifySock?.let { nsock ->
                        val np = DatagramPacket(ByteArray(4096), 4096)
                        if (runCatching { nsock.receive(np) }.isSuccess) {
                            received++
                            val text = String(np.data, 0, np.length, Charsets.UTF_8)
                            debugLog(app, "pkt[$received] " + oneline(text))
                            collectLocation(text, locations)
                        }
                    }
                }
                socket.close()
                runCatching { notifySock?.close() }
                notifySock = null
                debugLog(app, "listen done sent=$sent received=$received locations=${locations.size}")
                // 统一解析设备描述：收包循环里不同步拉 XML，避免 HTTP 慢导致漏包
                for (location in locations) {
                    val errors = mutableListOf<String>()
                    val device = parseDevice(location, errors)
                    if (device != null) {
                        debugLog(app, "device parsed: ${device.friendlyName}")
                        found[device.location] = device
                    } else {
                        debugLog(app, "device parse failed: $location (${errors.joinToString("; ")})")
                    }
                }
            }.onFailure {
                // 搜索异常（锁获取失败/组播被拒等）必须落日志，面板"秒回空"时可据此定位
                debugLog(context, "discover failed: ${it.message}")
                android.util.Log.e("DlnaCast", "discover failed: ${it.message}")
            }
            runCatching { notifySock?.close() }
            runCatching { lock?.release() }
            runCatching { wifiLock?.release() }
            debugLog(context, "discover done found=${found.size}")
            onDone(found.values.toList())
        }
    }

    /** 从 SSDP 报文提取设备描述地址：M-SEARCH 单播响应（HTTP 200）或 NOTIFY ssdp:alive 广播。 */
    private fun collectLocation(text: String, out: MutableSet<String>) {
        val upper = text.trimStart().uppercase()
        val isSearchResp = upper.startsWith("HTTP/1.1 200") || upper.startsWith("HTTP/1.0 200")
        val isAlive = upper.startsWith("NOTIFY") &&
            Regex("(?im)^NTS:[ \\t]*ssdp:alive").containsMatchIn(text)
        if (!isSearchResp && !isAlive) return
        val location = Regex("(?im)^LOCATION:[ \\t]*(.+)")
            .find(text)?.groupValues?.get(1)?.trim() ?: return
        out.add(location)
    }

    /** 日志安全：报文摘要单行化，避免换行污染文件日志。 */
    private fun oneline(text: String): String =
        text.take(120).replace("\r", "\\r").replace("\n", "\\n")

    /** HTTP 连接：优先绑定 Wi-Fi 网络，避免 Wi-Fi+流量同开时走蜂窝拉不到内网地址。 */
    private fun openBound(urlText: String): HttpURLConnection {
        val net = activeNetwork
        return if (net != null) net.openConnection(URL(urlText)) as HttpURLConnection
        else URL(urlText).openConnection() as HttpURLConnection
    }

    /** 拉取并解析设备描述 XML：friendlyName + AVTransport 控制地址。
     *  标签字面量正则提取：设备描述 XML 带默认命名空间 xmlns="urn:schemas-upnp-org:device-1-0"，
     *  Android DOM 的 getElementsByTagName 在其上匹配不到（实测电视 4 个 LOCATION 全解析为空），
     *  成熟投屏 SDK 同样按标签字面量提取。失败原因全部写入 errLog 便于远程定位。 */
    private fun parseDevice(location: String, errLog: MutableList<String>): CastDevice? {
        var xml: String? = null
        // HTTP 双通道：优先绑定 Wi-Fi 网络，失败回落默认网络
        activeNetwork?.let { net ->
            runCatching {
                val conn = net.openConnection(URL(location)) as HttpURLConnection
                conn.connectTimeout = 3000
                conn.readTimeout = 3000
                val code = conn.responseCode
                if (code in 200..299) {
                    xml = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                } else {
                    errLog += "wifi http $code"
                }
                conn.disconnect()
            }.onFailure { errLog += "wifi ${it.javaClass.simpleName}: ${it.message}" }
        }
        if (xml == null) {
            runCatching {
                val conn = URL(location).openConnection() as HttpURLConnection
                conn.connectTimeout = 3000
                conn.readTimeout = 3000
                xml = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            }.onFailure { errLog += "default ${it.javaClass.simpleName}: ${it.message}" }
        }
        val text = xml ?: return null
        val name = Regex("<friendlyName[^>]*>([^<]+)</friendlyName>", RegexOption.DOT_MATCHES_ALL)
            .find(text)?.groupValues?.get(1)?.trim()
        if (name == null) {
            errLog += "no friendlyName"
            return null
        }
        var control: String? = null
        for (block in Regex("<service[\\s>].*?</service>", RegexOption.DOT_MATCHES_ALL).findAll(text)) {
            if (!block.value.contains("AVTransport", ignoreCase = true)) continue
            control = Regex("<controlURL[^>]*>([^<]+)</controlURL>")
                .find(block.value)?.groupValues?.get(1)?.trim()
            break
        }
        if (control == null) {
            errLog += "no AVTransport"
            return null
        }
        // controlURL 相对路径补全：电视返回 "_urn:..._control"（无前导斜杠），必须补 "/"，否则拼出畸形地址
        val controlUrl = if (control.startsWith("http", true)) control
        else {
            val root = location.substring(0, location.indexOf('/', 8)).trimEnd('/')
            if (control.startsWith('/')) root + control else "$root/$control"
        }
        return CastDevice(name, controlUrl, location)
    }

    private fun soap(controlUrl: String, action: String, bodyInner: String, callback: SoapCallback?) {
        io.execute {
            val soapBody = (
                "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
                    "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
                    "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">" +
                    "<s:Body>" +
                    "<u:$action xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">" +
                    bodyInner +
                    "</u:$action>" +
                    "</s:Body></s:Envelope>"
                )
            val result: Pair<Boolean, String?> = runCatching {
                val conn = openBound(controlUrl)
                conn.connectTimeout = 5000
                conn.readTimeout = 8000
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
                conn.setRequestProperty(
                    "SOAPACTION",
                    "\"urn:schemas-upnp-org:service:AVTransport:1#$action\""
                )
                conn.outputStream.use { it.write(soapBody.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val resp = runCatching { conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) } }
                    .getOrNull()
                conn.disconnect()
                (code in 200..299) to resp
            }.getOrElse { false to (it.message ?: "网络错误") }
            callback?.onResult(result.first, result.second)
        }
    }

    fun setUri(controlUrl: String, uri: String, callback: SoapCallback) {
        soap(
            controlUrl, "SetAVTransportURI",
            "<InstanceID>0</InstanceID><CurrentURI>${xmlEscape(uri)}</CurrentURI>" +
                "<CurrentURIMetaData></CurrentURIMetaData>", callback
        )
    }

    fun play(controlUrl: String, callback: SoapCallback? = null) =
        soap(controlUrl, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>", callback)

    fun pause(controlUrl: String, callback: SoapCallback? = null) =
        soap(controlUrl, "Pause", "<InstanceID>0</InstanceID>", callback)

    fun stop(controlUrl: String, callback: SoapCallback? = null) =
        soap(controlUrl, "Stop", "<InstanceID>0</InstanceID>", callback)

    fun seek(controlUrl: String, seconds: Int, callback: SoapCallback? = null) = soap(
        controlUrl, "Seek",
        "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>${formatDlnaTime(seconds)}</Target>",
        callback
    )

    private fun formatDlnaTime(seconds: Int): String =
        String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds % 3600 / 60, seconds % 60)

    private fun xmlEscape(value: String): String = value
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")
}

/**
 * 单文件 HTTP 流服务：电视通过 Range 请求分段拉取手机上的歌曲文件。
 */
class CastFileServer(private val file: File) {
    @Volatile private var server: ServerSocket? = null
    @Volatile private var running = false
    @Volatile var port = -1
        private set
    private val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }

    fun start(onReady: (Boolean, Int) -> Unit) {
        stop()
        running = true
        Thread({
            runCatching {
                val socket = ServerSocket(0, 4, InetAddress.getByName("0.0.0.0"))
                server = socket
                port = socket.localPort
                onReady(true, port)
                while (running && !socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    pool.execute { handle(client) }
                }
            }.onFailure {
                onReady(false, -1)
            }
        }, "cast-file-server").apply { isDaemon = true }.start()
    }

    private fun handle(client: Socket) {
        runCatching {
            client.soTimeout = 15000
            val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
            val requestLine = reader.readLine() ?: return
            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] =
                    line.substring(idx + 1).trim()
            }
            if (!requestLine.startsWith("GET", true)) {
                respond(client, 405, "Method Not Allowed", null)
                return
            }
            val length = file.length()
            val range = headers["range"]
            val (from, to) = if (range != null) parseRange(range, length) else 0L to length - 1
            if (from < 0 || from >= length) {
                respond(client, 416, "Range Not Satisfiable", null)
                return
            }
            val out = client.getOutputStream()
            val end = to.coerceAtMost(length - 1)
            val contentLength = end - from + 1
            val header = buildString {
                append("HTTP/1.1 206 Partial Content\r\n" )
                append("Content-Type: video/x-matroska\r\n")
                append("Content-Length: $contentLength\r\n")
                append("Content-Range: bytes $from-$end/${length}\r\n")
                append("Accept-Ranges: bytes\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(header.toByteArray(Charsets.UTF_8))
            out.flush()
            BufferedInputStream(file.inputStream()).use { input ->
                var skipped = 0L
                while (skipped < from) {
                    val s = input.skip(from - skipped)
                    if (s <= 0) break
                    skipped += s
                }
                val buf = ByteArray(64 * 1024)
                var sent = 0L
                while (sent < contentLength) {
                    val n = input.read(buf, 0, minOf(buf.size.toLong(), contentLength - sent).toInt())
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    sent += n
                }
                out.flush()
            }
        }
        runCatching { client.close() }
    }

    private fun parseRange(header: String, length: Long): Pair<Long, Long> {
        // bytes=1234-5678 / bytes=1234-
        val match = Regex("bytes=(\\d*)-(\\d*)").find(header) ?: return 0L to length - 1
        val from = match.groupValues[1].toLongOrNull() ?: 0L
        val to = match.groupValues[2].toLongOrNull() ?: length - 1
        return from to to.coerceAtMost(length - 1)
    }

    private fun respond(client: Socket, code: Int, reason: String, body: String?) {
        runCatching {
            val out: OutputStream = client.getOutputStream()
            val bytes = (body?.toByteArray(Charsets.UTF_8)) ?: ByteArray(0)
            out.write(
                ("HTTP/1.1 $code $reason\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n")
                    .toByteArray(Charsets.UTF_8)
            )
            out.write(bytes)
            out.flush()
            client.close()
        }
    }

    fun stop() {
        running = false
        runCatching { server?.close() }
        server = null
    }
}
