package com.example.honortvnav

import android.content.Context
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

class WebManagerServer(
    private val context: Context,
    private val port: Int = 8899,
    private val getCurrentConfig: () -> NavConfig?,
    private val onConfigUpdated: (NavConfig) -> Unit
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        Thread {
            try {
                val server = ServerSocket(port)
                serverSocket = server
                while (running.get()) {
                    val client = server.accept()
                    Thread { handleClient(client) }.start()
                }
            } catch (_: Throwable) {}
        }.start()
    }

    fun stop() {
        running.set(false)
        try { serverSocket?.close() } catch (_: Throwable) {}
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 10000
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()

            val headerBytes = ArrayList<Byte>()
            var b: Int
            var endSeq = 0
            while (input.read().also { b = it } != -1) {
                headerBytes.add(b.toByte())
                endSeq = when {
                    endSeq == 0 && b == 13 -> 1
                    endSeq == 1 && b == 10 -> 2
                    endSeq == 2 && b == 13 -> 3
                    endSeq == 3 && b == 10 -> 4
                    else -> 0
                }
                if (endSeq == 4) break
            }
            if (headerBytes.isEmpty()) return

            val lines = String(headerBytes.toByteArray(), Charsets.UTF_8).split("\r\n")
            val parts = (lines.firstOrNull() ?: return).split(" ")
            val method = parts.getOrNull(0) ?: "GET"
            val path = parts.getOrNull(1) ?: "/"

            var contentLength = 0
            for (line in lines.drop(1)) {
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                }
            }

            val body = if (contentLength > 0) {
                val buf = ByteArray(contentLength)
                var read = 0
                while (read < contentLength) {
                    val n = input.read(buf, read, contentLength - read)
                    if (n <= 0) break
                    read += n
                }
                String(buf, 0, read, Charsets.UTF_8)
            } else ""

            when {
                method == "GET" && path == "/" -> sendResp(output, "text/html; charset=utf-8", buildHtml())
                method == "POST" && path == "/api/update_url" -> {
                    val res = handleUpdateUrl(body)
                    sendResp(output, "application/json; charset=utf-8", res.toString())
                }
                method == "POST" && path == "/api/push_raw" -> {
                    val res = handlePushRaw(body)
                    sendResp(output, "application/json; charset=utf-8", res.toString())
                }
                else -> sendResp(output, "text/plain; charset=utf-8", "Not Found", "404 Not Found")
            }
        } catch (_: Throwable) {
        } finally {
            try { socket.close() } catch (_: Throwable) {}
        }
    }

    private fun handleUpdateUrl(body: String): JSONObject {
        return try {
            val url = JSONObject(body).optString("url").trim()
            ListRepository.setRemoteUrl(context, url)
            val cfg = ListRepository.fetchRemoteAndSave(context, url)
            onConfigUpdated(cfg)
            JSONObject().put("ok", true).put("msg", "远程列表拉取并更新成功！共 ${cfg.categories.size} 个分类。")
        } catch (t: Throwable) {
            JSONObject().put("ok", false).put("msg", "更新失败：${t.message}")
        }
    }

    private fun handlePushRaw(body: String): JSONObject {
        return try {
            val raw = JSONObject(body).optString("content").trim()
            val cfg = ListRepository.saveCustomContent(context, raw)
            onConfigUpdated(cfg)
            JSONObject().put("ok", true).put("msg", "内容已直接推送到电视并生效！")
        } catch (t: Throwable) {
            JSONObject().put("ok", false).put("msg", "解析失败：${t.message}")
        }
    }

    private fun sendResp(output: OutputStream, type: String, body: String, status: String = "200 OK") {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        output.write(header.toByteArray(Charsets.UTF_8))
        output.write(bytes)
        output.flush()
    }

    private fun buildHtml(): String {
        val currentUrl = ListRepository.getRemoteUrl(context)
        val interfacesHtml = buildString {
            val cfg = getCurrentConfig()
            val items = cfg?.categories?.flatMap { it.items }?.filter { it.type == "interface" } ?: emptyList()
            if (items.isEmpty()) {
                append("<div style='color:#8b949e;font-size:13px;'>暂无接口条目</div>")
            } else {
                for (it in items) {
                    val safeUrl = it.url.replace("'", "\\'")
                    append(
                        """<div class="iface-row">
                          <div style="flex:1;overflow:hidden;">
                            <div style="font-weight:bold;font-size:14px;">${it.title}</div>
                            <div style="color:#8b949e;font-size:12px;word-break:break-all;">${it.url}</div>
                          </div>
                          <button class="copy-btn" onclick="copyText('$safeUrl')">复制</button>
                        </div>"""
                    )
                }
            }
        }

        return """<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>荣耀TV导航 · 手机助手</title>
<style>
  body { font-family: -apple-system, sans-serif; background: #0d1117; color: #e6edf3; margin: 0; padding: 16px; }
  .card { max-width: 680px; margin: 0 auto; background: #161b22; border-radius: 12px; padding: 18px; }
  h2, h3 { margin-top: 0; }
  input, textarea { width: 100%; box-sizing: border-box; background: #0d1117; color: #fff; border: 1px solid #30363d; border-radius: 8px; padding: 12px; font-size: 14px; margin-top: 8px; }
  textarea { height: 180px; font-family: monospace; }
  .btn { width: 100%; margin-top: 10px; padding: 12px; background: #2563eb; color: #fff; border: none; border-radius: 8px; font-size: 15px; font-weight: bold; cursor: pointer; }
  .iface-row { display: flex; align-items: center; gap: 10px; background: #0d1117; padding: 10px 12px; border-radius: 8px; margin-bottom: 8px; border: 1px solid #21262d; }
  .copy-btn { padding: 8px 14px; background: #1f6feb; color: #fff; border: none; border-radius: 6px; font-size: 13px; cursor: pointer; white-space: nowrap; }
  .msg { margin-bottom: 12px; padding: 10px; border-radius: 8px; display: none; }
  hr { border: 0; border-top: 1px solid #30363d; margin: 22px 0; }
</style>
</head>
<body>
<div class="card">
  <h2>荣耀TV导航 · 手机配源与接口复制</h2>
  <div id="msg" class="msg"></div>

  <h3>1. 预置 TVBox 接口（点复制后可推送到 FongMi/影视仓）</h3>
  $interfacesHtml

  <hr>
  <h3>2. 绑定 GitHub 远程 list.json 或 .m3u 地址</h3>
  <input id="url" type="text" value="$currentUrl" placeholder="https://raw.githubusercontent.com/你的用户名/仓库名/main/list.json">
  <button class="btn" onclick="updateUrl()">拉取并保存远程列表</button>

  <hr>
  <h3>3. 直接粘贴 JSON 或 M3U 推送到电视</h3>
  <textarea id="raw" placeholder='粘贴 list.json 或 #EXTM3U 内容...'></textarea>
  <button class="btn" style="background:#16a34a;" onclick="pushRaw()">直接推送到电视</button>
</div>
<script>
function showMsg(ok, text) {
  const el = document.getElementById('msg');
  el.style.display = 'block';
  el.style.background = ok ? '#166534' : '#991b1b';
  el.innerText = text;
  window.scrollTo(0, 0);
}
function copyText(text) {
  if (navigator.clipboard && navigator.clipboard.writeText) {
    navigator.clipboard.writeText(text).then(() => showMsg(true, '已复制接口：' + text));
  } else {
    const ta = document.createElement('textarea');
    ta.value = text;
    document.body.appendChild(ta);
    ta.select();
    document.execCommand('copy');
    document.body.removeChild(ta);
    showMsg(true, '已复制接口：' + text);
  }
}
async function updateUrl() {
  showMsg(true, '正在从远程拉取列表...');
  try {
    const res = await fetch('/api/update_url', {
      method: 'POST',
      headers: {'Content-Type': 'application/json'},
      body: JSON.stringify({ url: document.getElementById('url').value })
    });
    const d = await res.json();
    showMsg(d.ok, d.msg);
    if (d.ok) setTimeout(() => location.reload(), 1000);
  } catch (e) { showMsg(false, '请求失败: ' + e); }
}
async function pushRaw() {
  showMsg(true, '正在推送...');
  try {
    const res = await fetch('/api/push_raw', {
      method: 'POST',
      headers: {'Content-Type': 'application/json'},
      body: JSON.stringify({ content: document.getElementById('raw').value })
    });
    const d = await res.json();
    showMsg(d.ok, d.msg);
    if (d.ok) setTimeout(() => location.reload(), 1000);
  } catch (e) { showMsg(false, '请求失败: ' + e); }
}
</script>
</body>
</html>"""
    }
}
