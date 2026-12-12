package com.pla.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.net.Uri
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Shared playback logic for all screens.
 *
 * Kecepatan lagu berikutnya (keluhan Lutfi 2026-12-11: "lumayan lama
 * kemunculan lagu selanjutnya"): dulu pemutar hanya memegang SATU media
 * item, jadi setiap lagu habis aplikasi baru mulai menyelesaikan URL
 * lagu berikutnya dari nol (jaringan) — jeda itu yang terasa, dan itu
 * pula sebab tombol Berikutnya hilang dari notifikasi. Sekarang lagu
 * berikutnya menurut antrean/mode lanjut DISIAPKAN di dalam pemutar
 * sebagai media item kedua yang siap putar (URL sudah terselesaikan,
 * ExoPlayer sudah bisa memuat awalnya), termasuk lagu terkait mode
 * Campur / karya channel yang dicari SEBELUM antrean habis. Perpindahan
 * otomatis maupun tombol Berikutnya tinggal melompat ke item yang sudah
 * siap — tanpa menunggu jaringan.
 *
 * Playback paths: MediaController -> PlaybackService (utama), pemutar
 * lokal FallbackPlayback (cadangan bila service gagal total).
 */
@androidx.media3.common.util.UnstableApi
class PlayerCoordinator(
    private val appContext: Context,
    private val scope: CoroutineScope,
    onSongStarted: (Song) -> Unit = {},
    onStatus: (String) -> Unit = {},
    onPlaybackStateChanged: () -> Unit = {},
    private val onNeedReconnect: () -> Unit = {}
) : Player.Listener {

    // Callback UI bersifat sementara: activity terdepan memasangnya lewat
    // [bindUi] dan melepasnya saat hancur. Koordinatornya sendiri hidup
    // selama proses (singleton, lihat [get]) dengan scope-nya sendiri —
    // BUKAN lifecycleScope activity. Inilah perbaikan laporan Lutfi
    // 2026-12-11: dulu tiap activity membuat koordinator sendiri dengan
    // lifecycleScope; saat keluar aplikasi scope itu mati dan controller
    // dilepas, tetapi TransportBridge.handler tetap menunjuk koordinator
    // mati itu, sehingga tombol Berikutnya/Sebelumnya di notifikasi tidak
    // berfungsi di luar aplikasi dan antrean tidak pernah maju di latar
    // belakang (hanya mengulang dua lagu yang sudah disiapkan).
    private var uiOwner: Any? = null
    private var onSongStarted: (Song) -> Unit = onSongStarted
    private var onStatus: (String) -> Unit = onStatus
    private var onPlaybackStateChanged: () -> Unit = onPlaybackStateChanged

    /** Activity terdepan memasang callback tampilannya. */
    fun bindUi(
        owner: Any,
        onSongStarted: (Song) -> Unit,
        onStatus: (String) -> Unit,
        onPlaybackStateChanged: () -> Unit
    ) {
        uiOwner = owner
        this.onSongStarted = onSongStarted
        this.onStatus = onStatus
        this.onPlaybackStateChanged = onPlaybackStateChanged
    }

    /** Activity hancur: lepas callback-nya; pemutaran tetap jalan. */
    fun unbindUi(owner: Any) {
        if (uiOwner !== owner) return
        uiOwner = null
        onSongStarted = {}
        onStatus = {}
        onPlaybackStateChanged = {}
    }

    var controller: MediaController? = null
        private set

    /**
     * MediaController (dan ExoPlayer fallback) HANYA boleh disentuh dari
     * thread utama; pemanggilan dari thread lain melempar
     * IllegalStateException "MediaController method is called from a
     * wrong thread" (bukti run 48). Perintah transport bisa datang dari
     * mana saja (notifikasi, Bluetooth, service, UI), jadi semua pintu
     * masuk publik koordinator dialihkan ke thread utama di sini.
     */
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block()
        else mainHandler.post(block)
    }

    /** Keadaan putar terakhir yang diketahui; aman dibaca thread mana pun. */
    @Volatile
    private var lastKnownPlaying = false

    /** Koneksi ke PlaybackService milik koordinator sendiri (singleton),
     *  tidak dilepas saat activity hancur. */
    private var connection: PlayerConnection? = null

    /** Versi antrean terakhir yang ingatan putarnya sudah direset. */
    private var seenQueueVersion = -1L

    /**
     * Penjaga lanjut-otomatis (lihat PlaybackGuard): setiap lagu yang
     * mulai diputar adalah satu "sesi". Kejadian selesai/error hanya
     * boleh memindahkan lagu SATU kali per sesi, dan pemulihan aliran
     * lagu yang sama hanya dicoba satu kali per sesi.
     */
    private var playbackSession = 0L
    private var endedHandledSession = -1L
    private var recoveredSession = -1L
    private var pendingSong: Song? = null
    private var pendingLocalUri: String? = null
    private var serviceFailed = false
    private var serviceError: String? = null
    private var fallbackListenerAttached = false
    private var lastPlayedSong: Song? = null

    /**
     * Niat pengguna: lagu harus berbunyi. Bila service berhenti bersih
     * lalu hidup lagi (controller tersambung ulang ke pemutar kosong),
     * lagu terakhir diputar lagi — ketukan lagu tidak boleh hilang
     * ditelan controller basi. Berhenti/digeser hilang mematikan niat
     * ini (lihat PlaybackService yang memberi tahu lewat handler).
     */
    private var wantPlaying = false
        set(value) {
            field = value
            TransportBridge.playbackWanted = value
        }

    /** Simpan antrean+niat supaya bisa hidup lagi bila proses dibunuh. */
    private fun persistState() {
        Store.savePlaybackState(
            appContext, QueueManager.queue, QueueManager.currentIndex, wantPlaying
        )
    }

    /** Ids already played from the current queue (repeat avoidance). */
    private val playedIds = mutableSetOf<String>()
    private var fetchingMore = false
        set(value) {
            field = value
            // Service membaca ini: selama lagu lanjutan dicari,
            // notifikasi tidak boleh dicabut hanya karena lagu
            // berjalan sesaat berakhir (mati sendiri di latar +
            // notifikasi hilang, laporan Lutfi 2026-12-12).
            TransportBridge.continuationPending = value
        }

    /** Kegagalan resolusi URL beruntun; dibatasi supaya tidak berputar. */
    private var consecutiveResolveFailures = 0

    /** Lagu berikutnya yang SUDAH disiapkan sebagai media item kedua. */
    private var preparedNextSongId: String? = null
    private var preparedForSongId: String? = null
    private var prepareJob: Job? = null

    private var sleepJob: Job? = null

    init {
        YoutubeRepository.streamingQuality = Store.streamingQuality(appContext)
        YoutubeRepository.lowRamMode = PlayerFactory.isLowRam(appContext)
        // Proses baru (mis. sesudah dibunuh sistem saat aplikasi
        // dihapus dari aplikasi terakhir): pulihkan antrean terakhir
        // supaya lanjut otomatis di latar tidak kehilangan daftarnya.
        if (QueueManager.queue.isEmpty()) {
            val (songs, index) = Store.playbackQueue(appContext)
            if (songs.isNotEmpty() && index >= 0) {
                QueueManager.setQueue(songs, index)
                lastPlayedSong = songs[index]
                playedIds.addAll(songs.take(index).map { it.id })
                Log.i(
                    PlayerConnection.TAG,
                    "Antrean dipulihkan: ${songs.size} lagu, berjalan=${songs[index].title}"
                )
            }
        }
        // Perintah notifikasi/Bluetooth masuk ke koordinator yang hidup
        // (singleton seumur proses, bukan milik activity).
        registerTransportHandler()
    }

    private fun saveCurrentPosition() {
        val song = lastPlayedSong ?: return
        val player = activePlayer() ?: return
        val pos = player.currentPosition
        // Posisi terlalu dekat akhir tidak disimpan: memutar lagi lagu
        // itu akan berakhir dalam beberapa detik lalu meloncat.
        if (PlaybackGuard.shouldSavePosition(pos, player.duration)) {
            Store.saveLastPosition(appContext, song.id, pos)
        } else if (pos > 0) {
            Store.clearLastPosition(appContext, song.id)
        }
    }

    /**
     * Pastikan koordinator punya koneksi controller sendiri ke service.
     * Dipanggil singleton; aman dipanggil berulang.
     */
    fun ensureConnection() = onMain { ensureConnectionOnMain() }

    private fun ensureConnectionOnMain() {
        if (connection != null) {
            connection?.reconnect()
            return
        }
        connection = PlayerConnection(
            appContext,
            onConnected = { c -> attach(c) },
            onFailed = { error -> onServiceConnectionFailed(error) }
        )
    }

    fun attach(controller: MediaController) = onMain { attachOnMain(controller) }

    private fun attachOnMain(controller: MediaController) {
        if (this.controller === controller) {
            applySpeedAndRepeat(controller)
            return
        }
        this.controller?.removeListener(this)
        this.controller = controller
        serviceFailed = false
        controller.addListener(this)
        applySpeedAndRepeat(controller)
        val pending = pendingSong
        if (pending != null) {
            pendingSong = null
            val uri = pendingLocalUri
            pendingLocalUri = null
            if (uri != null) playLocal(pending, uri) else playSong(pending)
        } else if (wantPlaying && lastPlayedSong != null &&
            controller.playbackState == Player.STATE_IDLE &&
            controller.currentMediaItem?.mediaId != lastPlayedSong!!.id
        ) {
            // Service baru yang kosong sesudah berhenti bersih: putar
            // lagi lagu yang memang diniatkan berbunyi.
            playSong(lastPlayedSong!!)
        }
    }

    fun onServiceConnectionFailed(error: String) {
        serviceFailed = true
        serviceError = error
        Log.e(PlayerConnection.TAG, "Mengalihkan ke pemutar lokal. Sebab: $error")
        val pending = pendingSong
        if (pending != null) {
            pendingSong = null
            val uri = pendingLocalUri
            pendingLocalUri = null
            onStatus("Pemutar latar tidak terhubung ($error). Memutar langsung di aplikasi.")
            if (uri != null) playLocal(pending, uri) else playSong(pending)
        }
    }

    /**
     * Service baru hidup (proses sempat dibunuh): bila pengguna
     * terakhir memang sedang memutar, lanjutkan lagu berjalan dari
     * antrean tersimpan. Dipanggil PlaybackService.onCreate saja —
     * membuka aplikasi biasa tidak memutar sendiri.
     */
    fun resumePersistedIfWanted() = onMain {
        if (!Store.playbackWantPlaying(appContext)) return@onMain
        val current = QueueManager.current ?: return@onMain
        if (activePlayer()?.isPlaying == true) return@onMain
        Log.i(PlayerConnection.TAG, "Melanjutkan pemutaran latar: ${current.title}")
        wantPlaying = true
        lastPlayedSong = current
        ensureConnection()
        // attachOnMain memutar lagi bila controller tersambung ke
        // pemutar kosong; bila controller sudah ada, putar langsung.
        if (controller != null &&
            controller!!.playbackState == Player.STATE_IDLE
        ) {
            playSong(current)
        }
    }

    fun playIndex(index: Int) = onMain { playIndexOnMain(index) }

    private fun playIndexOnMain(index: Int) {
        val song = QueueManager.select(index) ?: return
        playSong(song)
    }

    fun playCurrent() = onMain { playCurrentOnMain() }

    private fun playCurrentOnMain() {
        QueueManager.current?.let { playSong(it) }
    }

    /** Putar berkas unduhan OFFLINE (tanpa jaringan). */
    fun playLocal(song: Song, localUri: String) = onMain { playLocalOnMain(song, localUri) }

    private fun playLocalOnMain(song: Song, localUri: String) {
        wantPlaying = true
        if (lastPlayedSong != null && lastPlayedSong!!.id != song.id) saveCurrentPosition()
        val player = activePlayer()
        if (player == null && !serviceFailed) {
            pendingSong = song
            pendingLocalUri = localUri
            onStatus("Menghubungkan ke pemutar...")
            ensureConnection()
            onNeedReconnect()
            return
        }
        try {
            val target = player ?: FallbackPlayback.get(appContext).also { attachFallbackListener(it) }
            preparedNextSongId = null
            preparedForSongId = null
            target.setMediaItem(mediaItemFor(song, localUri))
            target.prepare()
            applySpeedAndRepeat(target)
            target.play()
            onPlayed(song, offline = true)
        } catch (t: Throwable) {
            // Kegagalan apa pun saat memutar = status jujur, bukan crash.
            Log.e(PlayerConnection.TAG, "Putar offline gagal: ${t.message}", t)
            onStatus("Gagal memutar lagu offline. ${t.message ?: ""}")
        }
    }

    private fun playSong(song: Song, recoverySeek: Long? = null) {
        wantPlaying = true
        if (lastPlayedSong != null && lastPlayedSong!!.id != song.id) saveCurrentPosition()
        when {
            controller != null -> playVia(controller!!, song, recoverySeek)
            serviceFailed -> playVia(
                FallbackPlayback.get(appContext).also { attachFallbackListener(it) },
                song, recoverySeek
            )
            else -> {
                pendingSong = song
                onStatus("Menghubungkan ke pemutar...")
                ensureConnection()
                onNeedReconnect()
            }
        }
    }

    private fun mediaItemFor(song: Song, url: String): MediaItem =
        MediaItem.Builder()
            .setUri(Uri.parse(url))
            .setMediaId(song.id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.channel)
                    .setArtworkUri(if (song.thumbnailUrl.isBlank()) null else Uri.parse(song.thumbnailUrl))
                    .build()
            )
            .build()

    private fun playVia(player: Player, song: Song, recoverySeek: Long? = null) {
        onStatus("Memuat lagu: ${song.title}")
        scope.launch {
            try {
                val url = withContext(Dispatchers.IO) { resolveStream(song) }
                preparedNextSongId = null
                preparedForSongId = null
                player.setMediaItem(mediaItemFor(song, url))
                player.prepare()
                // Pemulihan aliran: lanjut dari posisi terputus, bukan
                // dari awal / posisi tersimpan lama.
                (recoverySeek ?: resumePosition(song))?.let { player.seekTo(it) }
                applySpeedAndRepeat(player)
                player.play()
                onPlayed(song, isRecovery = recoverySeek != null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Throwable, bukan hanya Exception: OutOfMemoryError di
                // HP RAM kecil (C30) sebelumnya lolos dari catch ini dan
                // menjadi "aplikasi terhenti" persis saat menekan putar.
                if (e is OutOfMemoryError) freeMemoryForRetry()
                // Satu lagu yang URL-nya gagal diselesaikan TIDAK BOLEH
                // mematikan pemutaran latar selamanya (dulu: status saja,
                // lalu notifikasi dicabut tenggang — lagu mati sendiri
                // sesudah beberapa lagu). Lewati ke lagu berikutnya,
                // dibatasi supaya kegagalan jaringan total tidak berputar.
                consecutiveResolveFailures++
                Log.e(
                    PlayerConnection.TAG,
                    "Resolusi gagal (${consecutiveResolveFailures}x) untuk " +
                        "'${song.title}': ${e.message}"
                )
                val skipLimit = if (e is OutOfMemoryError) 2 else MAX_RESOLVE_SKIPS
                if (wantPlaying && consecutiveResolveFailures <= skipLimit) {
                    onStatus("Lagu ini tidak bisa dimuat. Lanjut ke lagu berikutnya.")
                    advance(manual = false, reason = "resolusi URL gagal")
                } else {
                    wantPlaying = false
                    persistState()
                    onStatus("Gagal memutar lagu. ${e.message ?: "Periksa koneksi internet."}")
                }
            }
        }
    }

    /** Bebaskan cache gambar sesudah OOM supaya percobaan berikut lega. */
    private fun freeMemoryForRetry() {
        try {
            coil.Coil.imageLoader(appContext).memoryCache?.clear()
        } catch (_: Throwable) {
        }
        try {
            System.gc()
        } catch (_: Throwable) {
        }
    }

    private fun resolveStream(song: Song): String =
        streamResolverOverride?.invoke(song) ?: YoutubeRepository.resolveAudioUrl(song)

    private fun resumePosition(song: Song): Long? =
        PlaybackGuard.safeResumePosition(
            Store.lastPosition(appContext, song.id), song.durationSeconds
        )

    /** Kecepatan + mode ulang tersimpan diterapkan ke pemutar aktif. */
    fun applySpeedAndRepeat(player: Player? = activePlayer()) {
        val p = player ?: return
        try {
            p.setPlaybackSpeed(Store.playbackSpeed(appContext))
        } catch (_: Throwable) {
        }
        try {
            p.repeatMode = if (Store.repeatMode(appContext) == RepeatMode.ONE) {
                Player.REPEAT_MODE_ONE
            } else {
                Player.REPEAT_MODE_OFF
            }
        } catch (_: Throwable) {
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        Store.setPlaybackSpeed(appContext, speed)
        applySpeedAndRepeat()
    }

    fun setRepeatMode(mode: RepeatMode) {
        Store.setRepeatMode(appContext, mode)
        applySpeedAndRepeat()
        // Ulang Semua di ujung antrean butuh item bungkus disiapkan.
        prepareNextItem()
    }

    // ------------------------------------------------------------ timer tidur

    /** Mulai/ubah timer tidur; 0 = mati. Berhenti halus = jeda + status. */
    fun setSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        SleepTimer.start(minutes)
        if (minutes <= 0) {
            onStatus("Timer tidur mati.")
            return
        }
        onStatus("Timer tidur hidup: lagu berhenti dalam $minutes menit.")
        sleepJob = scope.launch {
            delay(minutes * 60_000L)
            if (!SleepTimer.isActive()) {
                saveCurrentPosition()
                activePlayer()?.pause()
                onStatus("Timer tidur habis. Lagu dijeda.")
                onPlaybackStateChanged()
            }
        }
    }

    /** Antrean diganti -> ingatan lagu terputar mulai dari nol lagi. */
    private fun syncQueueVersion() {
        val v = QueueManager.queueVersion
        if (v != seenQueueVersion) {
            seenQueueVersion = v
            playedIds.clear()
        }
    }

    private fun onPlayed(
        song: Song,
        offline: Boolean = false,
        isRecovery: Boolean = false
    ) {
        syncQueueVersion()
        lastPlayedSong = song
        consecutiveResolveFailures = 0
        playedIds.add(song.id)
        try {
            persistState()
            Store.addToHistory(appContext, song)
        } catch (t: Throwable) {
            // Menyimpan antrean/riwayat tidak boleh meng-crashing lagu
            // yang sudah mulai berbunyi (penyimpanan HP kecil lambat).
            Log.e(PlayerConnection.TAG, "Simpan keadaan putar gagal: ${t.message}")
        }
        // Sesi baru untuk lagu yang benar-benar mulai; pemulihan aliran
        // lagu yang sama BUKAN sesi baru, supaya penjaga selesai/error
        // tidak bisa berputar tanpa akhir (dulu tanda coba-lagi dihapus
        // di sini, sehingga error berulang memuat ulang terus).
        if (!isRecovery) {
            playbackSession++
        } else {
            // Pemulihan jalan: kejadian selesai berikutnya adalah akhir
            // lagu yang sungguhan dan boleh memajukan antrean (satu kali,
            // karena recoveredSession tetap menandai sesi ini).
            endedHandledSession = -1L
        }
        onSongStarted(song)
        onStatus(
            if (offline) "Memutar offline: ${song.title}, oleh ${song.channel}"
            else "Memutar: ${song.title}, oleh ${song.channel}"
        )
        if (!offline) prepareNextItem()
    }

    // ------------------------------------------- menyiapkan lagu berikutnya

    /**
     * Indeks lagu berikutnya menurut mode lanjut + mode ulang, dari
     * antrean yang ada. -1 = belum ada di antrean (perlu dicari dulu:
     * terkait Campur / karya channel).
     */
    private fun plannedNextIndex(): Int {
        syncQueueVersion()
        val queue = QueueManager.queue
        val curIdx = QueueManager.currentIndex
        if (queue.isEmpty() || curIdx < 0) return -1
        val wrap = RepeatPlanner.wrapIndex(queue.size, curIdx, Store.repeatMode(appContext))
        if (wrap != -1) return wrap
        return when (Store.nextMode(appContext)) {
            NextMode.SHUFFLE -> {
                val played = if (queue.all { it.id in playedIds }) {
                    playedIds - (QueueManager.current?.id ?: "")
                } else playedIds
                NextPlanner.shuffleNext(queue, curIdx, played)
            }
            NextMode.CHANNEL -> NextPlanner.channelNext(queue, curIdx, playedIds)
            NextMode.MIX -> NextPlanner.sequentialNext(queue.size, curIdx)
        }
    }

    /**
     * Siapkan lagu berikutnya sebagai media item kedua yang siap putar.
     * Bila antrean habis (Campur/Channel), lagu lanjutan dicari SEKARANG
     * selagi lagu berjalan — bukan sesudah lagu habis. Antrean berubah
     * (Putar Berikutnya/Tambah/Hapus) -> panggil lagi lewat
     * [refreshPreparedNext].
     */
    fun prepareNextItem() {
        val player = activePlayer() ?: return
        val current = QueueManager.current ?: return
        prepareJob?.cancel()
        prepareJob = scope.launch {
            try {
                // HP RAM kecil: beri lagu berjalan bernapas dulu.
                // Menyiapkan lagu berikut + mencari lanjutan + lagu
                // serupa bersamaan dengan lagu baru mulai adalah
                // lonjakan memori yang meng-crashing C30 saat putar.
                if (YoutubeRepository.lowRamMode) delay(3_000)
                var nextIdx = plannedNextIndex()
                if (nextIdx == -1) {
                    nextIdx = fetchContinuationEarly(current) ?: return@launch
                }
                val next = QueueManager.queue.getOrNull(nextIdx) ?: return@launch
                if (next.id == current.id) return@launch
                if (preparedNextSongId == next.id && preparedForSongId == current.id) return@launch
                val url = withContext(Dispatchers.IO) { resolveStream(next) }
                // Lagu berjalan sudah berganti selagi menyelesaikan URL?
                if (QueueManager.current?.id != current.id) return@launch
                val p = activePlayer() ?: return@launch
                // Pemutar harus benar-benar sedang memutar lagu ini;
                // kalau tidak, jangan sentuh timeline-nya.
                if (p.currentMediaItem?.mediaId != current.id) return@launch
                // Bersihkan timeline TANPA menyentuh lagu berjalan.
                // Kode lama membuang semua item selain satu dari ujung:
                // sesudah perpindahan otomatis timeline berisi
                // [lagu lama, lagu berjalan], sehingga yang terbuang
                // justru lagu berjalan — lagu meloncat sesudah beberapa
                // detik dan satu lagu terlewati (laporan Lutfi).
                PlaybackGuard.pruneTimeline(p)
                p.addMediaItem(mediaItemFor(next, url))
                preparedNextSongId = next.id
                preparedForSongId = current.id
                Log.i(PlayerConnection.TAG, "Lagu berikutnya siap: '${next.title}'")
                // Antrean hampir habis: cari lanjutan SEKARANG selagi
                // lagu berjalan, jangan menunggu lagu terakhir selesai
                // di latar (pencarian bisa >8 detik dan dulu tenggang
                // notifikasi membunuh service di tengah pencarian).
                if (QueueManager.remainingAfterCurrent() <= EARLY_CONTINUATION_REMAINING &&
                    Store.nextMode(appContext) != NextMode.SHUFFLE
                ) {
                    fetchContinuationEarly(current)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.i(PlayerConnection.TAG, "Menyiapkan lagu berikutnya gagal: ${e.message}")
            }
        }
    }

    /** Antrean berubah dari UI: siapkan ulang lagu berikutnya. */
    fun refreshPreparedNext() {
        preparedNextSongId = null
        preparedForSongId = null
        prepareNextItem()
    }

    /**
     * Antrean habis: cari lagu lanjutan lebih awal, tambahkan ke antrean,
     * kembalikan indeks pertamanya. Acak tidak mencari keluar antrean.
     *
     * ATURAN RESMI MODE (pelurusan Lutfi 2026-12-11): mode dipilih
     * pengguna sendiri dan TIDAK PERNAH berganti otomatis — label mode
     * tetap yang dipilih. Campur = antrean berjalan dulu, sesudahnya
     * MUSIK SERUPA (sejenis/segenre: pop lanjut pop, dangdut lanjut
     * dangdut), bukan campuran acak. Channel = hanya channel itu sampai
     * habis; sesudah habis lanjutannya musik serupa (atau berhenti bila
     * serupa pun tidak ada), label tetap Channel. Acak = acak di dalam
     * antrean saja tanpa pengulangan sampai habis.
     */
    private suspend fun fetchContinuationEarly(current: Song): Int? {
        if (fetchingMore) return null
        val mode = Store.nextMode(appContext)
        if (mode == NextMode.SHUFFLE) return null
        fetchingMore = true
        return try {
            // Pangkas lagu yang sudah jauh terlewati dulu: tanpa ini
            // semua lagu serupa ditolak appendSongs karena id-nya sudah
            // pernah ada di antrean yang tumbuh terus, lalu antrean
            // habis diam-diam dan pemutaran latar mati sendiri.
            QueueManager.prunePlayed()
            if (mode == NextMode.CHANNEL) {
                // Mode Channel: yang ditambahkan HANYA karya channel
                // yang sama, supaya yang terputar memang channel itu
                // sampai habis (permintaan Lutfi), bukan campuran
                // lagu serupa umum.
                val start = appendFresh {
                    val key = SearchRanker.normalize(current.channel)
                    YoutubeRepository.channelSongs(ChannelResult("", current.channel, ""))
                        .filter { SearchRanker.normalize(it.channel) == key }
                }
                if (start != -1) return start
                // Channel habis (mis. hanya 10 lagu, ya selesai 10 itu):
                // lanjutannya MUSIK SERUPA, label mode TETAP Channel —
                // tidak ada pergantian mode otomatis ke Campur.
                onStatus(
                    "Lagu dari channel ${current.channel} sudah habis. " +
                        "Berikutnya musik serupa. Mode tetap Berdasarkan Channel."
                )
            }
            val similarStart = fetchSimilarWidened(current)
            if (similarStart != -1) similarStart else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.i(PlayerConnection.TAG, "Cari lagu lanjutan awal gagal: ${e.message}")
            null
        } finally {
            fetchingMore = false
        }
    }

    /** Ambil daftar dari jaringan lalu tambahkan yang benar-benar baru. */
    private suspend fun appendFresh(fetch: () -> List<Song>): Int {
        val songs = withContext(Dispatchers.IO) { fetch() }
        val fresh = songs.filter { it.id !in playedIds }
        return QueueManager.appendSongs(fresh)
    }

    /**
     * Cari musik serupa dengan biji yang makin lebar sampai ada lagu
     * BARU yang bisa ditambahkan: terkait lagu berjalan, terkait lagu
     * terakhir antrean, karya channel, pencarian nama channel, lalu
     * pencarian judul. Satu hasil yang isinya lagu lama semua tidak
     * boleh mengakhiri pemutaran latar (laporan Lutfi 2026-12-12).
     */
    private suspend fun fetchSimilarWidened(current: Song): Int {
        val lastInQueue = QueueManager.queue.lastOrNull()
        val attempts: List<() -> List<Song>> = listOf(
            { YoutubeRepository.relatedSongs(current) },
            {
                if (lastInQueue != null && lastInQueue.id != current.id) {
                    YoutubeRepository.relatedSongs(lastInQueue)
                } else emptyList()
            },
            { YoutubeRepository.channelSongs(ChannelResult("", current.channel, "")) },
            { YoutubeRepository.search(current.channel) },
            { YoutubeRepository.search(current.title) }
        )
        for (attempt in attempts) {
            try {
                val start = appendFresh(attempt)
                if (start != -1) {
                    persistState()
                    return start
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.i(PlayerConnection.TAG, "Percobaan lagu serupa gagal: ${e.message}")
            }
        }
        return -1
    }

    private fun attachFallbackListener(player: Player) {
        if (fallbackListenerAttached) return
        fallbackListenerAttached = true
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                this@PlayerCoordinator.onPlaybackStateChanged(playbackState)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                this@PlayerCoordinator.onMediaItemTransition(mediaItem, reason)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                this@PlayerCoordinator.onPlaybackStateChanged()
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                handleStreamError()
            }
        })
    }

    // --- Transport controls ---

    private fun activePlayer(): Player? = controller ?: FallbackPlayback.peek()

    fun isPlaying(): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper()) return lastKnownPlaying
        val playing = activePlayer()?.isPlaying == true
        lastKnownPlaying = playing
        return playing
    }

    fun currentPositionMs(): Long =
        if (Looper.myLooper() == Looper.getMainLooper()) {
            activePlayer()?.currentPosition ?: 0L
        } else 0L

    fun durationMs(): Long =
        if (Looper.myLooper() == Looper.getMainLooper()) {
            activePlayer()?.duration ?: 0L
        } else 0L

    fun seekTo(positionMs: Long) = onMain { seekToOnMain(positionMs) }

    private fun seekToOnMain(positionMs: Long) {
        activePlayer()?.seekTo(positionMs)
    }

    fun togglePlayPause() = onMain { togglePlayPauseOnMain() }

    private fun togglePlayPauseOnMain() {
        val player = activePlayer() ?: run {
            QueueManager.current?.let { playSong(it) }
            return
        }
        if (player.isPlaying) {
            saveCurrentPosition()
            wantPlaying = false
            persistState()
            player.pause()
        } else {
            wantPlaying = true
            persistState()
            player.play()
        }
        onPlaybackStateChanged()
    }

    /** Berhenti sungguhan (tombol Stop Bluetooth/notifikasi). */
    fun stopPlayback() = onMain { stopPlaybackOnMain() }

    private fun stopPlaybackOnMain() {
        wantPlaying = false
        persistState()
        lastKnownPlaying = false
        saveCurrentPosition()
        activePlayer()?.stop()
        onStatus("Pemutaran dihentikan.")
        onPlaybackStateChanged()
    }

    fun playNext() = onMain { playNextOnMain() }

    private fun playNextOnMain() {
        // Item berikutnya sudah siap di pemutar: lompat seketika,
        // tanpa menunggu penyelesaian URL dari jaringan.
        val player = activePlayer()
        val preparedId = preparedNextSongId
        if (player != null && preparedId != null &&
            player.currentMediaItemIndex + 1 < player.mediaItemCount &&
            player.getMediaItemAt(player.currentMediaItemIndex + 1).mediaId == preparedId
        ) {
            saveCurrentPosition()
            player.seekToNextMediaItem()
            player.play()
            return
        }
        advance(manual = true, reason = "tombol Berikutnya")
    }

    /**
     * Advance menurut mode lanjut (Campur/Channel/Acak) + mode ulang.
     * Dipakai tombol Berikutnya (manual) dan akhir lagu (otomatis)
     * bila item siap tidak ada. Alasan pindah dicatat di log supaya
     * laporan lagu meloncat berikutnya membawa bukti.
     */
    private fun advance(manual: Boolean, reason: String = "") {
        Log.i(
            PlayerConnection.TAG,
            "Pindah lagu berikutnya (manual=$manual, alasan=$reason, " +
                "lagu=${QueueManager.current?.title}, sesi=$playbackSession)"
        )
        val queue = QueueManager.queue
        val cur = QueueManager.current
        if (queue.isEmpty() || cur == null) {
            onStatus("Tidak ada lagu berikutnya.")
            return
        }
        if (!manual && RepeatPlanner.shouldRepeatOne(Store.repeatMode(appContext), manual)) {
            // REPEAT_MODE_ONE pemutar biasanya menangani ini; jaring aman.
            playIndex(QueueManager.currentIndex)
            return
        }
        val idx = plannedNextIndex()
        if (idx != -1) {
            if (idx == 0 && QueueManager.currentIndex == queue.size - 1) {
                playedIds.clear()
            }
            playIndex(idx)
            return
        }
        when (Store.nextMode(appContext)) {
            NextMode.SHUFFLE -> finishPlaybackHonestly()
            NextMode.CHANNEL -> fetchMoreFromChannel(cur)
            NextMode.MIX -> fetchRelated(cur)
        }
    }

    private fun fetchMoreFromChannel(cur: Song) {
        if (fetchingMore) return
        fetchingMore = true
        onStatus("Mencari lagu lain dari channel ${cur.channel}...")
        scope.launch {
            try {
                QueueManager.prunePlayed()
                val start = appendFresh {
                    val key = SearchRanker.normalize(cur.channel)
                    YoutubeRepository.channelSongs(ChannelResult("", cur.channel, ""))
                        .filter { SearchRanker.normalize(it.channel) == key }
                }
                if (start != -1) {
                    playIndex(start)
                } else {
                    // Channel habis: lanjut musik SERUPA, mode tidak
                    // berganti otomatis (label tetap Berdasarkan Channel).
                    onStatus(
                        "Lagu dari channel ${cur.channel} sudah habis. " +
                            "Lanjut musik serupa. Mode tetap Berdasarkan Channel."
                    )
                    val similarStart = fetchSimilarWidened(cur)
                    if (similarStart != -1) {
                        playIndex(similarStart)
                    } else {
                        finishPlaybackHonestly()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                onStatus("Gagal mencari lagu dari channel ${cur.channel}. ${e.message ?: ""}")
            } finally {
                fetchingMore = false
            }
        }
    }

    private fun fetchRelated(cur: Song) {
        if (fetchingMore) return
        fetchingMore = true
        onStatus("Antrean habis, mencari musik serupa...")
        scope.launch {
            try {
                QueueManager.prunePlayed()
                val start = fetchSimilarWidened(cur)
                if (start != -1) {
                    playIndex(start)
                } else {
                    finishPlaybackHonestly()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                onStatus("Gagal mencari musik serupa. ${e.message ?: "Periksa koneksi internet."}")
            } finally {
                fetchingMore = false
            }
        }
    }

    /**
     * Antrean + serupa benar-benar habis: berhenti dengan status jujur
     * dan niat memutar dimatikan, supaya notifikasi boleh hilang —
     * bukan mati diam-diam di tengah daftar yang masih ada.
     */
    private fun finishPlaybackHonestly() {
        wantPlaying = false
        persistState()
        onStatus("Tidak ada lagu berikutnya lagi. Pemutaran selesai.")
        onPlaybackStateChanged()
    }

    /**
     * Tandai lagu Tidak disukai: tersimpan permanen, dikeluarkan dari
     * antrean, dan bila sedang diputar langsung pindah ke berikutnya.
     * Lagu itu tidak tampil lagi di mana pun (saringan repository).
     */
    fun dislikeSong(song: Song) = onMain {
        DislikedSongs.mark(appContext, song)
        val wasCurrent = QueueManager.current?.id == song.id
        QueueManager.removeById(song.id)
        preparedNextSongId = null
        preparedForSongId = null
        persistState()
        onStatus("Tidak disukai: ${song.title}. Lagu ini tidak akan tampil lagi.")
        if (wasCurrent && wantPlaying) {
            advance(manual = true, reason = "lagu tidak disukai")
        } else {
            prepareNextItem()
        }
        onPlaybackStateChanged()
    }

    fun playPrevious() = onMain { playPreviousOnMain() }

    private fun playPreviousOnMain() {
        val prev = QueueManager.previousIndex()
        if (prev == -1) {
            // Seperti aplikasi profesional: di lagu pertama, Sebelumnya
            // mengulang lagu ini dari awal.
            val player = activePlayer()
            if (player != null && QueueManager.current != null) {
                player.seekTo(0)
                player.play()
                onStatus("Mengulang dari awal: ${QueueManager.current!!.title}")
            } else {
                onStatus("Tidak ada lagu sebelumnya.")
            }
            return
        }
        playIndex(prev)
    }

    // --- Listener pemutar (service & fallback berbagi jalur ini) ---

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        // Perpindahan ke item yang sudah disiapkan (otomatis habis lagu
        // atau tombol Berikutnya): samakan antrean + catat riwayat +
        // siapkan lagu sesudahnya.
        val newId = mediaItem?.mediaId ?: return
        val current = QueueManager.current
        if (current != null && current.id == newId) return
        val idx = QueueManager.queue.indexOfFirst { it.id == newId }
        if (idx < 0) return
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) return
        val song = QueueManager.select(idx) ?: return
        preparedNextSongId = null
        preparedForSongId = null
        onPlayed(song)
        onPlaybackStateChanged()
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        // Kejadian untuk media item yang bukan lagu antrean berjalan
        // (mis. pemutar dipakai jalur lain) bukan urusan antrean ini:
        // jangan memajukan antrean karenanya.
        val itemId = activePlayer()?.currentMediaItem?.mediaId
        if (itemId != null && QueueManager.current != null &&
            itemId != QueueManager.current!!.id &&
            itemId != preparedNextSongId
        ) {
            onPlaybackStateChanged()
            return
        }
        if (playbackState == Player.STATE_ENDED) {
            // Item siap membuat pemutar berpindah sendiri (tidak ENDED);
            // ENDED berarti tidak ada item siap. Penjaga: pindah hanya
            // SATU kali per sesi dan hanya bila lagu benar-benar selesai.
            // Berakhir jauh sebelum durasi = aliran terpotong, pulihkan
            // lagu yang sama dulu — jangan langsung melewati lagu.
            val player = activePlayer()
            val position = player?.currentPosition ?: -1L
            val duration = player?.duration ?: -1L
            val decision = PlaybackGuard.endedDecision(
                positionMs = position,
                durationMs = duration,
                alreadyHandled = endedHandledSession == playbackSession,
                alreadyRecovered = recoveredSession == playbackSession
            )
            Log.i(
                PlayerConnection.TAG,
                "Lagu berakhir: posisi=$position durasi=$duration " +
                    "keputusan=$decision sesi=$playbackSession " +
                    "lagu=${QueueManager.current?.title}"
            )
            when (decision) {
                PlaybackGuard.EndedDecision.IGNORE_DUPLICATE -> Unit
                PlaybackGuard.EndedDecision.RECOVER_SAME -> {
                    endedHandledSession = playbackSession
                    handleStreamError(recoveryPositionMs = position)
                }
                PlaybackGuard.EndedDecision.ADVANCE -> {
                    endedHandledSession = playbackSession
                    QueueManager.current?.let {
                        Store.clearLastPosition(appContext, it.id)
                    }
                    val p = activePlayer()
                    val hasPreparedItem = preparedNextSongId != null && p != null &&
                        p.currentMediaItemIndex + 1 < p.mediaItemCount &&
                        p.getMediaItemAt(p.currentMediaItemIndex + 1).mediaId ==
                        preparedNextSongId
                    if (!hasPreparedItem) {
                        // Item siap tidak ada di timeline (gagal dimuat/
                        // terbuang): tetap maju. Dulu keadaan ini berhenti
                        // diam-diam lalu notifikasi dicabut tenggang.
                        preparedNextSongId = null
                        preparedForSongId = null
                        advance(manual = false, reason = "lagu selesai")
                    }
                }
            }
        }
        if (playbackState == Player.STATE_BUFFERING) watchForLongBuffering()
        onPlaybackStateChanged()
    }

    private var bufferingWatchSongId: String? = null
    private fun watchForLongBuffering() {
        val song = QueueManager.current ?: return
        if (bufferingWatchSongId == song.id) return
        bufferingWatchSongId = song.id
        scope.launch {
            delay(15_000)
            val player = activePlayer()
            if (player != null && player.playbackState == Player.STATE_BUFFERING &&
                QueueManager.current?.id == song.id
            ) {
                onStatus("Menunggu jaringan... sinyal lemah, lagu akan lanjut begitu jaringan kembali.")
            }
            bufferingWatchSongId = null
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        lastKnownPlaying = isPlaying
        onPlaybackStateChanged()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        // Jeda/putar dari notifikasi & Bluetooth juga niat pengguna:
        // simpan supaya pemulihan proses tidak memutar lagu yang
        // memang sedang dijeda pengguna, dan sebaliknya.
        if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
            wantPlaying = playWhenReady
            persistState()
        }
    }

    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
        val itemId = activePlayer()?.currentMediaItem?.mediaId
        if (itemId != null && QueueManager.current != null &&
            itemId != QueueManager.current!!.id
        ) return
        handleStreamError()
    }

    /**
     * Error aliran di tengah lagu: coba pulihkan LAGU YANG SAMA sekali
     * dengan URL segar dari posisi terputus. Baru bila pemulihan pun
     * gagal, pindah SATU lagu berikutnya — tidak beruntun melewati
     * lagu-lagu lain (laporan Lutfi).
     */
    private fun handleStreamError(recoveryPositionMs: Long? = null) {
        val song = QueueManager.current
        if (song != null && recoveredSession != playbackSession) {
            recoveredSession = playbackSession
            val position = recoveryPositionMs
                ?: activePlayer()?.currentPosition?.takeIf { it > 0 }
            Log.i(
                PlayerConnection.TAG,
                "Aliran terputus di posisi $position, memulihkan lagu " +
                    "yang sama: ${song.title} (sesi=$playbackSession)"
            )
            YoutubeRepository.clearCachedStream(song)
            onStatus("Aliran lagu terputus, mencoba memuat ulang lagu yang sama.")
            playSong(song, recoverySeek = position)
        } else if (song != null && endedHandledSession != playbackSession) {
            endedHandledSession = playbackSession
            Log.i(
                PlayerConnection.TAG,
                "Pemulihan gagal untuk ${song.title}; pindah satu lagu " +
                    "berikutnya (sesi=$playbackSession)"
            )
            onStatus("Lagu ini tidak bisa diputar. Lanjut ke lagu berikutnya.")
            advance(manual = false, reason = "pemulihan aliran gagal")
        } else {
            onStatus("Gagal memutar lagu. Aliran mungkin sudah kedaluwarsa atau koneksi bermasalah.")
        }
    }

    companion object {
        @Volatile
        private var instance: PlayerCoordinator? = null

        /**
         * Koordinator tunggal seumur proses dengan scope-nya sendiri.
         * Activity hanya memasang/melepas callback UI; antrean, mode
         * lanjut, penyiapan lagu berikutnya, dan handler notifikasi/
         * Bluetooth tetap hidup saat tidak ada activity (di luar
         * aplikasi / layar terkunci) selama service memutar lagu.
         */
        fun get(context: Context): PlayerCoordinator {
            val existing = instance
            if (existing != null) {
                existing.registerTransportHandler()
                existing.ensureConnection()
                return existing
            }
            return synchronized(this) {
                instance ?: PlayerCoordinator(
                    appContext = context.applicationContext,
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
                ).also {
                    instance = it
                    it.ensureConnection()
                }
            }
        }

        /**
         * Jahitan bukti emulator: ganti penyelesaian URL aliran dengan
         * nada lokal supaya antrean latar bisa dibuktikan tanpa jaringan.
         * Null di pemakaian nyata.
         */
        @Volatile
        var streamResolverOverride: ((Song) -> String)? = null

        /** Sisa lagu segini -> lanjutan dicari lebih awal di latar. */
        const val EARLY_CONTINUATION_REMAINING = 3

        /** Batas lewati lagu yang gagal dimuat secara beruntun. */
        const val MAX_RESOLVE_SKIPS = 5
    }

    private fun registerTransportHandler() {
        TransportBridge.handler = { action ->
            when (action) {
                TransportBridge.Action.NEXT -> playNext()
                TransportBridge.Action.PREVIOUS -> playPrevious()
                TransportBridge.Action.STOP -> stopPlayback()
            }
        }
    }
}
