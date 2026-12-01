package com.example.videosaver

import android.app.Application
import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class Quality(val label: String, val height: Int?, val sizeBytes: Long?)

data class UiState(
    val url: String = "",
    val ready: Boolean = false,
    val loading: Boolean = false,
    val title: String? = null,
    val thumb: String? = null,
    val duration: Int = 0,
    val qualities: List<Quality> = emptyList(),
    val selected: Int = 0,
    val format: String = "MP4",
    val downloading: Boolean = false,
    val progress: Float = 0f,
    val status: String = "",
    val error: String? = null,
)

val FORMATS = listOf("MP4", "MKV", "WEBM", "MP3", "M4A")

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state
    private var cancelled = false
    private val processId = "download"

    init {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                YoutubeDL.getInstance().init(app)
                FFmpeg.getInstance().init(app)
                _state.update { it.copy(ready = true) }
            } catch (e: Exception) {
                _state.update { it.copy(error = "ইঞ্জিন চালু করা যায়নি: ${e.message}") }
            }
        }
    }

    fun setUrl(u: String) = _state.update { it.copy(url = u.trim()) }
    fun selectQuality(i: Int) = _state.update { it.copy(selected = i) }
    fun selectFormat(f: String) = _state.update { it.copy(format = f) }

    fun fetchInfo() {
        val url = _state.value.url
        if (!url.startsWith("http")) {
            _state.update { it.copy(error = "সঠিক লিংক দিন") }
            return
        }
        _state.update { it.copy(loading = true, error = null, title = null, status = "") }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val info = YoutubeDL.getInstance().getInfo(url)
                val formats = info.formats ?: emptyList()
                val audioSize = formats
                    .filter { (it.vcodec ?: "none") == "none" && (it.acodec ?: "none") != "none" }
                    .maxOfOrNull { sizeOf(it.fileSize, it.fileSizeApproximate) } ?: 0L
                val byHeight = formats
                    .filter { (it.vcodec ?: "none") != "none" && it.height > 0 }
                    .groupBy { it.height }
                val list = mutableListOf(Quality("সেরা মান", null, null))
                byHeight.keys.sortedDescending().forEach { h ->
                    val v = byHeight[h]!!.maxOf { sizeOf(it.fileSize, it.fileSizeApproximate) }
                    list.add(Quality("${h}p", h, if (v > 0) v + audioSize else null))
                }
                _state.update {
                    it.copy(
                        loading = false, title = info.title, thumb = info.thumbnail,
                        duration = info.duration, qualities = list, selected = 0
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = "ভিডিও পাওয়া যায়নি (পাবলিক লিংক দিন): ${e.message?.take(120)}") }
            }
        }
    }

    private fun sizeOf(exact: Long, approx: Long) = if (exact > 0) exact else approx

    fun download() {
        val s = _state.value
        if (s.downloading) return
        cancelled = false
        _state.update { it.copy(downloading = true, progress = 0f, status = "শুরু হচ্ছে…", error = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val tmp = File(getApplication<Application>().cacheDir, "dl_${System.currentTimeMillis()}").apply { mkdirs() }
            try {
                val req = YoutubeDLRequest(s.url)
                req.addOption("--no-playlist")
                req.addOption("--no-mtime")
                req.addOption("-o", "${tmp.absolutePath}/%(title).80s.%(ext)s")
                val fmt = s.format.lowercase()
                if (fmt == "mp3" || fmt == "m4a") {
                    req.addOption("-x")
                    req.addOption("--audio-format", fmt)
                } else {
                    val h = s.qualities.getOrNull(s.selected)?.height
                    val f = if (h == null) "bv*+ba/b" else "bv*[height<=$h]+ba/b[height<=$h]"
                    req.addOption("-f", f)
                    if (fmt == "mp4") req.addOption("-S", "res,vcodec:h264,acodec:m4a")
                    req.addOption("--merge-output-format", fmt)
                }
                YoutubeDL.getInstance().execute(req, processId) { p, _, _ ->
                    if (p >= 0) _state.update { it.copy(progress = p / 100f, status = "ডাউনলোড হচ্ছে… ${p.toInt()}%") }
                }
                val out = tmp.listFiles()?.filter { !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                    ?.maxByOrNull { it.length() } ?: throw Exception("ফাইল পাওয়া যায়নি")
                saveToDownloads(out)
                _state.update { it.copy(downloading = false, progress = 1f, status = "সম্পন্ন! Downloads/VideoSaver ফোল্ডারে সেভ হয়েছে") }
            } catch (e: Exception) {
                val msg = if (cancelled) "বাতিল করা হয়েছে" else null
                _state.update {
                    it.copy(downloading = false, status = msg ?: "", error = if (msg == null) "ডাউনলোড ব্যর্থ: ${e.message?.take(150)}" else null)
                }
            } finally {
                tmp.deleteRecursively()
            }
        }
    }

    fun cancel() {
        cancelled = true
        YoutubeDL.getInstance().destroyProcessById(processId)
    }

    private suspend fun saveToDownloads(f: File) = withContext(Dispatchers.IO) {
        val ctx = getApplication<Application>()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension) ?: "application/octet-stream"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, f.name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/VideoSaver")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw Exception("সেভ করা যায়নি")
        ctx.contentResolver.openOutputStream(uri)!!.use { out -> f.inputStream().use { it.copyTo(out) } }
    }
}
