package com.example.honortvnav

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : AppCompatActivity() {

    private lateinit var tvTitle: TextView
    private lateinit var tvStatusBar: TextView
    private lateinit var categoryContainer: LinearLayout
    private lateinit var itemContainer: LinearLayout
    private var webServer: WebManagerServer? = null
    private var currentConfig: NavConfig? = null
    private var selectedCategoryIndex = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvTitle = findViewById(R.id.tv_app_title)
        tvStatusBar = findViewById(R.id.tv_status_bar)
        categoryContainer = findViewById(R.id.category_container)
        itemContainer = findViewById(R.id.item_container)

        val ip = getLocalIpAddress() ?: "127.0.0.1"
        tvStatusBar.text = "手机一键复制接口 / 更新列表：http://$ip:8899"

        findViewById<Button>(R.id.btn_refresh).setOnClickListener {
            refreshFromRemote()
        }

        try {
            val cfg = ListRepository.loadLocalOrDefault(this)
            renderConfig(cfg)
        } catch (t: Throwable) {
            Toast.makeText(this, "加载列表失败: ${t.message}", Toast.LENGTH_LONG).show()
        }

        webServer = WebManagerServer(
            context = this,
            port = 8899,
            getCurrentConfig = { currentConfig },
            onConfigUpdated = { newCfg ->
                runOnUiThread {
                    selectedCategoryIndex = 0
                    renderConfig(newCfg)
                    Toast.makeText(this, "列表已更新：${newCfg.name}", Toast.LENGTH_SHORT).show()
                }
            }
        ).also { it.start() }
    }

    private fun refreshFromRemote() {
        val url = ListRepository.getRemoteUrl(this)
        if (url.isEmpty()) {
            Toast.makeText(this, "请先用手机打开屏幕上方网址，填入你的 GitHub list.json 地址", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, "正在从远程刷新列表...", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val cfg = ListRepository.fetchRemoteAndSave(this, url)
                runOnUiThread {
                    selectedCategoryIndex = 0
                    renderConfig(cfg)
                    Toast.makeText(this, "远程列表刷新成功！", Toast.LENGTH_SHORT).show()
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    Toast.makeText(this, "刷新失败: ${t.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun renderConfig(cfg: NavConfig) {
        currentConfig = cfg
        tvTitle.text = "${cfg.name} (${cfg.version})"
        categoryContainer.removeAllViews()

        cfg.categories.forEachIndexed { idx, cat ->
            val btn = Button(this).apply {
                text = cat.name
                textSize = 18f
                setTextColor(Color.WHITE)
                setBackgroundResource(R.drawable.tv_item_bg)
                isFocusable = true
                isSelected = (idx == selectedCategoryIndex)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    110
                ).apply { bottomMargin = 14 }
                setOnClickListener {
                    selectedCategoryIndex = idx
                    renderConfig(cfg)
                }
            }
            categoryContainer.addView(btn)
        }

        renderItems(cfg.categories.getOrNull(selectedCategoryIndex)?.items ?: emptyList())
    }

    private fun renderItems(items: List<NavItem>) {
        itemContainer.removeAllViews()
        for (item in items) {
            val tag = when (item.type) {
                "apk" -> "[一键装壳]"
                "stream" -> "[直播播放]"
                else -> "[复制接口]"
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.tv_item_bg)
                isFocusable = true
                isClickable = true
                setPadding(28, 22, 28, 22)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 14 }
            }

            val titleTv = TextView(this).apply {
                text = "$tag  ${item.title}"
                textSize = 20f
                setTextColor(Color.WHITE)
            }
            val descTv = TextView(this).apply {
                text = item.desc.ifEmpty { item.url }
                textSize = 14f
                setTextColor(Color.parseColor("#94A3B8"))
            }
            row.addView(titleTv)
            row.addView(descTv)

            row.setOnClickListener { handleItemClick(item) }
            itemContainer.addView(row)
        }
    }

    private fun handleItemClick(item: NavItem) {
        when (item.type) {
            "apk" -> {
                ApkDownloader.downloadAndInstall(
                    context = this,
                    urlStr = item.url,
                    fileName = item.title,
                    onProgress = { msg -> runOnUiThread { tvStatusBar.text = msg } },
                    onError = { err ->
                        runOnUiThread {
                            tvStatusBar.text = err
                            Toast.makeText(this, err, Toast.LENGTH_LONG).show()
                        }
                    }
                )
            }
            "stream" -> {
                val intent = Intent(this, PlayerActivity::class.java).apply {
                    putExtra("url", item.url)
                    putExtra("title", item.title)
                }
                startActivity(intent)
            }
            else -> {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("TVBoxInterface", item.url))
                Toast.makeText(this, "已复制到电视剪贴板！", Toast.LENGTH_SHORT).show()
                AlertDialog.Builder(this)
                    .setTitle("${item.title}（已复制到剪贴板）")
                    .setMessage("接口地址：\n${item.url}\n\n用法：打开已安装的 FongMi 影视 -> 设置 -> 点播配置，直接粘贴即可（或在手机浏览器打开本机 8899 端口一键复制推送）。")
                    .setPositiveButton("知道了", null)
                    .show()
            }
        }
    }

    private fun getLocalIpAddress(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (iface.isLoopback || !iface.isUp) continue
                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr.hostAddress
                    }
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        webServer?.stop()
    }
}
