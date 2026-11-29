package com.yukselis.protocol.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yukselis.engine.combat.CombatAction
import com.yukselis.engine.core.GameMode
import com.yukselis.engine.core.PromptKind
import com.yukselis.engine.core.WorldState
import com.yukselis.engine.i18n.Lang
import com.yukselis.engine.save.IronmanSaveException
import com.yukselis.engine.save.SaveManager
import com.yukselis.engine.save.SlotInfo
import com.yukselis.engine.story.ActionRejected
import com.yukselis.engine.story.BagView
import com.yukselis.engine.story.CombatView
import com.yukselis.engine.story.DailyView
import com.yukselis.engine.story.JournalView
import com.yukselis.engine.story.NoticeKind
import com.yukselis.engine.story.NoticeView
import com.yukselis.engine.story.Outcome
import com.yukselis.engine.story.RegionView
import com.yukselis.engine.story.SceneView
import com.yukselis.engine.story.SkillsView
import com.yukselis.engine.story.StatusView
import com.yukselis.engine.story.StoryEngine
import com.yukselis.engine.system.Stat
import com.yukselis.engine.world.HubAction
import com.yukselis.protocol.YukselisApplication
import com.yukselis.protocol.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

private const val TAG = "Yukselis"
private const val AUTO_DELAY_MS = 650L
private const val FAST_AUTO_DELAY_MS = 120L

enum class UiMessage { SAVED, LOADED, LOAD_FAILED, IRONMAN_NO_MANUAL, ACTION_FAILED, NO_CHECKPOINT }

/**
 * Yalnız bir sekmede ya da alt sayfada görünen görünümler (Yetenekler, Çanta, Daha fazla'nın sayfaları, son ekranı).
 * İlk okunduklarında kurulurlar: her eylemde (her savaş turunda) hepsi yeniden üretilmez, yalnız o an ekranda olan
 * üretilir. Bir üretici istisna fırlatırsa o görünüm boş kalır, uygulama çökmez (QA P2-10).
 */
class GameViews(private val engine: StoryEngine, private val state: WorldState, private val lang: Lang) {
    val skills: SkillsView? by lazy { safe { engine.skills(state, lang) } }
    val bag: BagView? by lazy { safe { engine.bag(state, lang) } }
    val daily: DailyView? by lazy { safe { engine.daily(state, lang) } }
    val map: List<RegionView> by lazy { safe { engine.map(state, lang) } ?: emptyList() }
    val journal: JournalView? by lazy { safe { engine.journal(state, lang) } }
    val relations: com.yukselis.engine.story.RelationsView? by lazy { safe { engine.relations(state, lang) } }
    val ranking: com.yukselis.engine.story.RankingView? by lazy { safe { engine.ranking(state, lang) } }
    val ending: com.yukselis.engine.story.EndingView? by lazy { safe { engine.endingView(state, lang) } }
    /** "Önceki sahneler" sayfası: düğme için ucuz bir denetim, pasajlar sayfa açılınca çözülür. */
    val hasHistory: Boolean = state.sceneId != WorldState.HUB && state.history.isNotEmpty()
    val history: List<com.yukselis.engine.story.PassageView> by lazy { safe { engine.history(state, lang) } ?: emptyList() }

    private fun <T> safe(block: () -> T): T? = try {
        block()
    } catch (e: RuntimeException) {
        Log.e(TAG, "Görünüm kurulamadı", e)
        null
    }
}

data class UiState(
    val lang: Lang,
    /** İçerik yüklendi; başlık ekranının düğmeleri ancak o zaman açılır (QA P0-1). */
    val engineReady: Boolean = false,
    val settings: Settings,
    val game: WorldState? = null,
    val scene: SceneView? = null,
    val status: StatusView? = null,
    /** Sekme/alt sayfa görünümleri: okununca kurulur ([GameViews]). */
    val views: GameViews? = null,
    /** Süren savaş; varken Hikaye sekmesi savaş ekranını gösterir. */
    val combat: CombatView? = null,
    /** Otomatik tur açık. */
    val autoCombat: Boolean = false,
    /** Son seçimin ürettiği bildirimler (XP, seviye, unvan). Bir sonraki seçimde temizlenir. */
    val freshNotices: List<NoticeView> = emptyList(),
    /** Hikaye dışı eylemlerin (dağıtım, üretim, istem) bildirimleri; Hikaye dışındaki sekmelerde kısa kartlar. */
    val actionNotices: List<NoticeView> = emptyList(),
    /** Tam ekran kutlama kartı: seviye atlama, evrim, sınıf. Dokununca kapanır. */
    val celebration: List<NoticeView> = emptyList(),
    /**
     * Her seçimde artar; daktilo efekti ve animasyonlar bunu anahtar olarak kullanır. Hikaye eylemleri (seçim, gün
     * akışı) çizildikleri andaki değeri geri yollar: tutmuyorsa eylem bayattır ve yok sayılır.
     */
    val turn: Int = 0,
    val slots: List<Pair<String, SlotInfo?>> = emptyList(),
    val message: UiMessage? = null,
    /** Uzun aradan sonra açılan kayıtta dönüş özeti (DECISIONS #130). */
    val recap: com.yukselis.engine.story.RecapView? = null,
    /** Döngü sonu görüldü: başlıkta New Game+ seçeneği. */
    val newGamePlusUnlocked: Boolean = false,
    /** Başlık ekranı Arşiv / Kodeks görünümü (Paket 7). */
    val archive: com.yukselis.engine.story.ArchiveView? = null,
    /** Android 13+ bildirim izni reddedildi (bir daha kendiliğinden istenmez). */
    val notificationDenied: Boolean = false,
) {
    val inGame: Boolean get() = game != null
    val autosave: SlotInfo? get() = slots.firstOrNull { it.first == SaveManager.AUTO }?.second
    val skills: SkillsView? get() = views?.skills
    val bag: BagView? get() = views?.bag
    val daily: DailyView? get() = views?.daily
    val map: List<RegionView> get() = views?.map ?: emptyList()
    val journal: JournalView? get() = views?.journal
    val relations: com.yukselis.engine.story.RelationsView? get() = views?.relations
    val ranking: com.yukselis.engine.story.RankingView? get() = views?.ranking

    /** Son ekranı: epilog kartları (Aşama 7). */
    val ending: com.yukselis.engine.story.EndingView? get() = views?.ending
}

/**
 * Arayüzün tek durum kaynağı. Oyun mantığı burada değil, engine modülündedir;
 * ViewModel yalnızca motoru çağırır, sonucu gösterir ve kaydeder.
 *
 * İş parçacıkları: oyun durumu yalnız ana iş parçacığında değişir. Kayıt dosyası okuma/yazma ve JSON çözme her zaman
 * [com.yukselis.protocol.data.SaveQueue]'nun tek sıralı kuyruğundadır (ana iş parçacığında dosya okunmaz); yazmalar
 * uygulama kapsamındadır ve ViewModel temizlense de tamamlanır.
 */
class GameViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as YukselisApplication
    private val queue get() = app.saveQueue

    private val _ui = MutableStateFlow(
        UiState(lang = app.settings.language(), settings = app.settings.settings(), newGamePlusUnlocked = app.settings.newGamePlusUnlocked(), notificationDenied = app.settings.notificationPermissionDenied()),
    )
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    init {
        refreshSlots()
    }

    private var warming = false

    /** Bir kayıt yükleniyor (arka planda okunuyor): o sırada gelen eylemler eski duruma uygulanmasın diye yok sayılır. */
    private var busy = false

    /** İçerik yüklenmeden gelen bildirim; yükleme bitince açılır. */
    private var pendingNote: String? = null

    /**
     * İçeriği (~6,6 MB YAML) arka planda yükler; ana iş parçacığı hazır olmadan motora dokunmaz (QA P0-1).
     * Arayüz ilk kare çizildikten sonra çağırır: açılışla aynı anda yüklenince ilk kare yavaşlıyordu.
     */
    fun warmUp() {
        if (warming) return
        warming = true
        viewModelScope.launch {
            val arch = withContext(Dispatchers.Default) {
                val loaded = runCatching { app.engine }.onFailure { Log.e(TAG, "İçerik yüklenemedi", it) }.isSuccess
                if (loaded) runCatching { buildArchive(_ui.value.lang) }.getOrNull() else null
            }
            _ui.update { it.copy(engineReady = true, archive = arch) }
            pendingNote?.let { note ->
                pendingNote = null
                openFromNotification(note)
            }
        }
    }

    fun newGame(name: String, ironman: Boolean, newGamePlus: Boolean = false) {
        if (!_ui.value.engineReady || busy) return
        stopAuto()
        // Eski bir ileti (ör. başarısız "Devam et") yeni oyunun içinde çıkmasın.
        _ui.update { it.copy(message = null) }
        queue.launch { app.saves.clearCheckpoint() }
        val mode = if (ironman) GameMode.IRONMAN else GameMode.NORMAL
        val ngPlus = newGamePlus && app.settings.newGamePlusUnlocked()
        val state = app.engine.newGame(name, mode, seed = Random.nextLong(), previousGames = app.settings.completedGames(), newGamePlus = ngPlus)
        show(state, emptyList(), loaded = true)
        persistAuto(state)
    }

    fun continueGame() = load(SaveManager.AUTO)

    /**
     * [turn]: seçeneğin çizildiği andaki tur sayacı. Çift dokunuşta ikinci dokunuş eski ekranın düğmesinden gelir ve
     * yeni sahneye uygulanırdı (seçenek kimlikleri sık tekrar eder: `tamam`, `devam`); sayaç tutmuyorsa yok sayılır.
     */
    fun choose(choiceId: String, turn: Int) {
        if (busy || turn != _ui.value.turn) return
        val current = _ui.value.game ?: return
        val outcome = runCatching { app.engine.choose(current, choiceId, _ui.value.lang) }
            .onFailure { e ->
                Log.e(TAG, "Seçim başarısız: $choiceId", e)
                _ui.update { it.copy(message = UiMessage.ACTION_FAILED) }
            }
            .getOrNull() ?: return
        // Savaş başladı: Normal modda ölüm sonrası dönülecek kayıt noktası seçimden önceki durumdur.
        if (current.combat == null && outcome.state.combat != null) {
            queue.launch { app.saves.saveCheckpoint(current) }
        }
        show(outcome.state, outcome.notices)
        persistAuto(outcome.state)
    }

    // ---- Gün akışı ----

    /** Gün akışı eylemi: bir yuva harcar (kamp günü bitirir); olay ya da savaş başlayabilir. [turn]: bkz. [choose]. */
    fun hubAction(action: HubAction, turn: Int) {
        if (busy || turn != _ui.value.turn) return
        val current = _ui.value.game ?: return
        val outcome = try {
            app.engine.hubAction(current, action, _ui.value.lang)
        } catch (e: RuntimeException) {
            Log.i(TAG, "Akış eylemi reddedildi: ${e.message}")
            _ui.update { it.copy(message = UiMessage.ACTION_FAILED) }
            return
        }
        if (current.combat == null && outcome.state.combat != null) {
            queue.launch { app.saves.saveCheckpoint(current) }
        }
        show(outcome.state, outcome.notices)
        persistAuto(outcome.state)
    }

    // ---- Savaş ----

    private var autoJob: Job? = null

    fun combatAction(action: CombatAction) {
        val current = _ui.value.game ?: return
        if (current.combat == null) return
        act(advanceTurn = false) { s, l -> app.engine.combatAction(s, action, l) }
        // Savaş bitti: hikaye yeni sahneyle sürer, daktilo efekti yeniden başlasın.
        if (_ui.value.game?.combat == null) _ui.update { it.copy(turn = it.turn + 1, freshNotices = it.actionNotices, actionNotices = emptyList(), autoCombat = false) }
    }

    private fun stopAuto() {
        autoJob?.cancel()
        autoJob = null
        _ui.update { it.copy(autoCombat = false) }
    }

    /** Otomatik tur: savaş bitene, infaz gelene ya da can %30'un altına düşene kadar önerilen eylemleri oynar. */
    fun toggleAuto() {
        if (_ui.value.autoCombat) {
            autoJob?.cancel()
            _ui.update { it.copy(autoCombat = false) }
            return
        }
        _ui.update { it.copy(autoCombat = true) }
        autoJob = viewModelScope.launch {
            while (_ui.value.autoCombat) {
                val s = _ui.value.game ?: break
                val c = s.combat ?: break
                if (s.dead || c.pendingExecution != null || s.player.hp * 100 / s.player.maxHp < 30) break
                combatAction(app.engine.autoCombatAction(s))
                // Eylem reddedildiyse durum değişmez: sonsuz döngüye girme.
                if (_ui.value.game === s) break
                delay(if (_ui.value.settings.fastCombat) FAST_AUTO_DELAY_MS else AUTO_DELAY_MS)
            }
            _ui.update { it.copy(autoCombat = false) }
        }
    }

    /**
     * Normal modda ölüm: savaş başındaki kayıt noktasına döner; yoksa otomatik kayda, onun yedeğine ya da operasyon
     * öncesi kayda ([SaveManager.loadRecovery]). Hiçbiri yoksa ölüm ekranında kalınır ve bir ileti gösterilir: sekmeler
     * açıktır, oyuncu Kayıtlar'dan bir kayıt yükleyebilir ya da ana menüye dönebilir (başlıktaki "Devam et" ölü kaydı
     * yeniden açacağı için oraya kendiliğinden atılmaz).
     */
    fun returnToCheckpoint() {
        stopAuto()
        val current = _ui.value.game ?: return backToTitle()
        if (busy) return
        busy = true
        viewModelScope.launch {
            val state = try {
                // Kuyrukta: ölü durumun bekleyen otomatik kaydı önce yazılır, sonra dosyalar okunur.
                withContext(queue.dispatcher) {
                    runCatching { app.saves.loadRecovery(current)?.let { app.engine.sanitize(it) } }
                        .onFailure { Log.e(TAG, "Kayıt noktası açılamadı", it) }
                        .getOrNull()
                }
            } finally {
                busy = false
            }
            if (state == null) {
                _ui.update { it.copy(message = UiMessage.NO_CHECKPOINT) }
                return@launch
            }
            show(state, emptyList(), loaded = true)
            persistAuto(state)
        }
    }

    // ---- Sistem eylemleri ----

    /** Kart, gösterildiği istemin türü ve konusuyla birlikte yanıt verir; istem değiştiyse motor reddeder. */
    fun resolvePrompt(kind: PromptKind, subject: String?, optionId: String) =
        act { s, l -> app.engine.resolvePrompt(s, optionId, l, kind, subject) }

    /**
     * [expectedFree]: onay penceresinin çizildiği andaki serbest puan. Çift dokunuşta ikinci onay aynı dağıtımı bir kez
     * daha harcardı; serbest puan artık tutmuyorsa yok sayılır.
     */
    fun allocate(points: Map<Stat, Int>, expectedFree: Int) {
        if (_ui.value.status?.freePoints != expectedFree) return
        act { s, l -> app.engine.allocate(s, points, l) }
    }

    fun craft(recipeId: String) = act { s, l -> app.engine.craft(s, recipeId, l) }

    fun useItem(itemId: String) = act { s, l -> app.engine.useItem(s, itemId, l) }

    fun train() = act { s, l -> app.engine.train(s, l) }

    fun clearActionNotices() {
        _ui.update { it.copy(actionNotices = emptyList()) }
    }

    /** Yalnız hata ayıklama: örnek büyük an (MainActivity `demo_moment`). */
    fun demoMoment(kind: String) {
        val list = com.yukselis.protocol.ui.system.MomentDemo.notices(kind, _ui.value.lang)
        if (list.isNotEmpty()) _ui.update { it.copy(celebration = list) }
    }

    fun dismissCelebration() {
        _ui.update { it.copy(celebration = emptyList()) }
    }

    /** Hikaye dışı eylem: tur sayacını ilerletmez; bildirimler eylem kartı ve gerekirse kutlama olur. */
    private fun act(advanceTurn: Boolean = false, block: (WorldState, Lang) -> Outcome) {
        if (busy) return
        val current = _ui.value.game ?: return
        val outcome = try {
            block(current, _ui.value.lang)
        } catch (e: ActionRejected) {
            Log.i(TAG, "Eylem reddedildi: ${e.message}")
            _ui.update { it.copy(message = UiMessage.ACTION_FAILED) }
            return
        } catch (e: RuntimeException) {
            // Bozuk ya da eski içerikle uyumsuz kayıt oyunu çökertmesin.
            Log.e(TAG, "Eylem başarısız", e)
            _ui.update { it.copy(message = UiMessage.ACTION_FAILED) }
            return
        }
        render(outcome.state, _ui.value.freshNotices, advanceTurn)
        val big = celebrations(outcome.notices)
        _ui.update { it.copy(actionNotices = outcome.notices - big.toSet(), celebration = it.celebration + big) }
        persistAuto(outcome.state)
    }

    fun setLanguage(lang: Lang) {
        if (lang == _ui.value.lang) return
        app.settings.setLanguage(lang)
        val arch = if (_ui.value.engineReady) runCatching { buildArchive(lang) }.getOrNull() else null
        _ui.update { it.copy(lang = lang, archive = arch ?: it.archive) }
        // Bildirimler eski dilde çözülmüştü; yeniden çizerken temizlenir.
        _ui.value.game?.let { render(it, emptyList(), advanceTurn = false) }
        _ui.update { it.copy(actionNotices = emptyList(), celebration = emptyList()) }
    }

    fun updateSettings(transform: (Settings) -> Settings) {
        val before = _ui.value.settings
        val updated = transform(before)
        app.settings.save(updated)
        _ui.update { it.copy(settings = updated) }
        if (updated.notifications != before.notifications) {
            com.yukselis.protocol.data.Notifications.schedule(getApplication(), updated.notifications)
        }
    }

    /** Android 13+ bildirim izni sonucu: reddedildiyse ayar kapanır ve bir daha kendiliğinden istenmez. */
    fun onNotificationPermission(granted: Boolean) {
        app.settings.setNotificationPermissionDenied(!granted)
        _ui.update { it.copy(notificationDenied = !granted) }
        updateSettings { it.copy(notifications = granted) }
    }

    /**
     * Bildirimden açıldı: bildirimin küçük olayı tohumlanır. İçerik yüklenmeden (Activity.onCreate) gelirse yükleme
     * bitene kadar bekler; motor ve kayıt ana iş parçacığında açılmaz. Ekranda oyun yoksa otomatik kayıt arka planda
     * yüklenir. Ekranda oyun varsa yalnız durum güncellenir: sahne yeniden başlamaz, kutlama ve bildirimler silinmez;
     * bildirim eskidiyse (motor aynı durumu döndürür) hiçbir şey yapılmaz.
     */
    fun openFromNotification(noteId: String) {
        if (!_ui.value.engineReady) {
            pendingNote = noteId
            return
        }
        if (busy) return
        val current = _ui.value.game
        if (current != null) {
            if (current.ended || current.dead) return
            val opened = runCatching { app.engine.openNotification(current, noteId) }.getOrNull() ?: return
            if (opened === current) return
            render(opened, _ui.value.freshNotices, advanceTurn = false)
            persistAuto(opened)
            return
        }
        busy = true
        viewModelScope.launch {
            val opened = try {
                withContext(queue.dispatcher) {
                    runCatching {
                        app.saves.load(SaveManager.AUTO)?.let { app.engine.sanitize(it) }
                            ?.takeIf { !it.ended && !it.dead }
                            ?.let { app.engine.openNotification(it, noteId) }
                    }.onFailure { Log.e(TAG, "Bildirim açılamadı", it) }.getOrNull()
                }
            } finally {
                busy = false
            }
            if (opened == null || _ui.value.game != null) return@launch
            show(opened, emptyList(), loaded = true)
            persistAuto(opened)
        }
    }

    fun saveTo(slot: String) {
        if (busy) return
        val state = _ui.value.game ?: return
        queue.launch {
            val message = try {
                app.saves.save(slot, state)
                UiMessage.SAVED
            } catch (_: IronmanSaveException) {
                UiMessage.IRONMAN_NO_MANUAL
            }
            val slots = app.saves.allSlots()
            _ui.update { it.copy(message = message, slots = slots) }
        }
    }

    private class Loaded(val state: WorldState, val recap: com.yukselis.engine.story.RecapView?)

    /**
     * Kayıt yükler. Dosya okuma, çözme ve içerikle uzlaştırma kayıt kuyruğunda yapılır (ana iş parçacığında değil);
     * kuyruk sıralı olduğundan önceki oturumun bekleyen otomatik kaydı yüklemeden önce yazılmış olur.
     */
    fun load(slot: String) {
        if (!_ui.value.engineReady || busy) return
        stopAuto()
        // Eski bir ileti (ör. önceki başarısız yükleme) yeni oyunun içinde çıkmasın.
        _ui.update { it.copy(message = null) }
        val previous = _ui.value.game
        val lang = _ui.value.lang
        val manual = slot != SaveManager.AUTO
        busy = true
        viewModelScope.launch {
            val loaded = try {
                withContext(queue.dispatcher) {
                    runCatching {
                        val data = app.saves.loadData(slot) ?: return@runCatching null
                        val state = app.engine.sanitize(data.state)
                        if (manual) {
                            // Yüklemeden önce mevcut oturumu "Önceki oturum" satırına al: yanlış yükleme geri alınabilir (UI_REVIEW B3).
                            if (previous != null) runCatching { app.saves.savePreviousSession(previous) }
                            // Kayıt noktası yüklenen zaman çizgisine taşınır: eski oturumun noktası ileri sıçratmasın.
                            runCatching { app.saves.rebaseCheckpoint(state) }
                        }
                        // Uzun bir aradan sonra dönülüyorsa: dünya durumundan ve önemli seçimlerden kısa bir özet.
                        val savedAt = data.savedAtMillis
                        val recap = if (savedAt > 0 && System.currentTimeMillis() - savedAt >= RECAP_AFTER_MS && !state.ended) {
                            runCatching { app.engine.recap(state, lang) }.getOrNull()
                        } else {
                            null
                        }
                        Loaded(state, recap)
                    }.onFailure { Log.e(TAG, "Kayıt yüklenemedi: $slot", it) }.getOrNull()
                }
            } finally {
                busy = false
            }
            if (loaded == null) {
                _ui.update { it.copy(message = UiMessage.LOAD_FAILED) }
                return@launch
            }
            show(loaded.state, emptyList(), loaded = true)
            // Görünüm kurulamadıysa (render iletiyi yazdı) durum değişmemiştir.
            if (_ui.value.game !== loaded.state) return@launch
            _ui.update { it.copy(message = if (manual) UiMessage.LOADED else it.message, recap = loaded.recap) }
            if (manual) {
                // Otomatik kayıt yüklenen oturumu göstersin: hemen çıkılırsa "Devam et" yükleme öncesi oturumu açmasın.
                persistAuto(loaded.state)
                refreshSlots()
            }
        }
    }

    fun dismissRecap() {
        _ui.update { it.copy(recap = null) }
    }

    /** Uygulama arka plana alındığında MainActivity çağırır. Yazma uygulama kapsamındadır: ekran kapansa da tamamlanır. */
    fun autosave() {
        if (busy) return
        _ui.value.game?.let { persistAuto(it) }
    }

    fun backToTitle() {
        stopAuto()
        autosave()
        _ui.update {
            it.copy(game = null, scene = null, status = null, views = null, combat = null, autoCombat = false,
                freshNotices = emptyList(), actionNotices = emptyList(), celebration = emptyList())
        }
        refreshSlots()
    }

    fun consumeMessage() {
        _ui.update { it.copy(message = null) }
    }

    /** [loaded]: durum bir eylemin sonucu değil, yüklenen/yeni başlayan bir oyun (operasyon öncesi kayıt yazılmaz). */
    private fun show(state: WorldState, notices: List<NoticeView>, loaded: Boolean = false) {
        // Operasyon başlıyor: hemen önceki durum ayrı bir yuvaya kaydedilir (geri dönüp hazırlanabilmek için).
        val previous = _ui.value.game
        val opKind = com.yukselis.engine.world.MissionKind.OPERATION
        if (!loaded && previous != null && previous.seed == state.seed && previous.mission?.kind != opKind && state.mission?.kind == opKind &&
            previous.mode != GameMode.IRONMAN
        ) {
            queue.launch {
                app.saves.saveBeforeOperation(previous)
                val info = app.saves.slotInfo(SaveManager.OPERATION, previous, System.currentTimeMillis())
                _ui.update { it.copy(slots = it.slots.with(info)) }
            }
        }
        render(state, notices, advanceTurn = true)
        _ui.update { it.copy(actionNotices = emptyList(), celebration = celebrations(notices)) }
    }

    /**
     * Büyük an (seviye, evrim, sınıf, Benzersiz yetenek, sıralama, sınır kırılması) varsa, o anın yetenek/unvan/Yankı
     * bildirimleri de aynı karta girer.
     */
    private fun celebrations(notices: List<NoticeView>): List<NoticeView> {
        val big = notices.filter { com.yukselis.protocol.ui.system.momentOf(it) != null }
        if (big.isEmpty()) return emptyList()
        val shown = setOf(NoticeKind.SKILL, NoticeKind.TITLE, NoticeKind.ECHO)
        return big + notices.filter { it !in big && it.kind in shown }
    }

    /**
     * Her eylemde yalnız her ekranda gereken görünümler (sahne, durum, savaş) kurulur; sekme ve alt sayfa görünümleri
     * [GameViews] içinde, okununca. Görünümler önce hesaplanır, sonra duruma yazılır (`update` lambdası çekişmede
     * yeniden çalışabilir; motor çağrıları onun içinde durmaz).
     */
    private fun render(state: WorldState, notices: List<NoticeView>, advanceTurn: Boolean) {
        val lang = _ui.value.lang
        // Görünüm üreticilerinden biri istisna fırlatırsa uygulama çökmesin (QA P2-10); durum değişmeden kalır.
        val scene: SceneView
        val status: StatusView
        val combat: CombatView?
        val views: GameViews
        try {
            val engine = app.engine
            scene = engine.view(state, lang, withHistory = false)
            status = engine.status(state, lang)
            combat = engine.combatView(state, lang)
            views = GameViews(engine, state, lang)
        } catch (e: RuntimeException) {
            Log.e(TAG, "Görünüm kurulamadı", e)
            _ui.update { it.copy(message = UiMessage.ACTION_FAILED) }
            return
        }
        _ui.update {
            it.copy(
                game = state,
                scene = scene,
                status = status,
                views = views,
                combat = combat,
                freshNotices = notices,
                turn = if (advanceTurn) it.turn + 1 else it.turn,
            )
        }
    }

    private fun buildArchive(lang: Lang): com.yukselis.engine.story.ArchiveView = app.engine.archive(
        unlockedEndings = app.settings.endingsSeen(),
        unlockedArchetypes = app.settings.archetypesSeen(),
        unlockedClasses = app.settings.hiddenClassesSeen(),
        unlockedSkills = app.settings.uniqueSkillsSeen(),
        completedGames = app.settings.completedGames(),
        lang = lang,
        // Son özetlerindeki {oyuncu}: son oynanan karakterin adı, yoksa varsayılan ad.
        playerName = _ui.value.autosave?.playerName ?: app.getString(com.yukselis.protocol.R.string.default_player_name),
    )

    /** Son: bitirilmiş oyun meta kaydına girer (Döngü sonu New Game+'ı açar; Arşiv güncellenir). */
    private fun recordEnding(state: WorldState) {
        val ending = app.engine.endingOf(state) ?: return
        // Son görünümü ekrandakiyle aynıdır (bir kez kurulur); ekranda başka durum varsa burada kurulur.
        val ui = _ui.value
        val view = if (ui.game === state) ui.ending else runCatching { app.engine.endingView(state, ui.lang) }.getOrNull()
        app.settings.recordEnding(state.seed, ending.id, ending.id == StoryEngine.LOOP_ENDING, view?.archetypeId)
        val arch = buildArchive(ui.lang)
        _ui.update { it.copy(newGamePlusUnlocked = app.settings.newGamePlusUnlocked(), archive = arch) }
    }

    /** Biten oyun bir kez kaydedilir (arka plana her alınışta yeniden değil). */
    private var recordedEnding: WorldState? = null

    private fun persistAuto(state: WorldState) {
        if (app.settings.recordProgress(app.engine.unlockedHiddenClasses(state), app.engine.unlockedUniqueSkills(state))) {
            val arch = buildArchive(_ui.value.lang)
            _ui.update { it.copy(archive = arch) }
        }
        if (state.ended && recordedEnding !== state) {
            recordedEnding = state
            recordEnding(state)
        }
        // Birleştirilen tek bekleyen kayıt: yalnız en son durum yazılır. Slot listesi yeniden okunmaz; otomatik kayıt
        // satırı bellekteki durumdan güncellenir.
        queue.autosave(state) { info -> _ui.update { it.copy(slots = it.slots.with(info)) } }
    }

    /** Bütün slotları diskten okur (kuyrukta, ana iş parçacığının dışında): açılış, başlığa dönüş, yükleme sonrası. */
    private fun refreshSlots() {
        viewModelScope.launch(queue.dispatcher) {
            val slots = runCatching { app.saves.allSlots() }.onFailure { Log.e(TAG, "Kayıtlar okunamadı", it) }.getOrNull() ?: return@launch
            _ui.update { it.copy(slots = slots) }
        }
    }
}

/** Slot listesinde tek satırı günceller; satır yoksa (liste henüz okunmadıysa) ekler. */
private fun List<Pair<String, SlotInfo?>>.with(info: SlotInfo): List<Pair<String, SlotInfo?>> =
    if (any { it.first == info.slot }) map { if (it.first == info.slot) it.first to info else it } else this + (info.slot to info)

/** Dönüş özeti için en az bu kadar ara (2 gün). */
private const val RECAP_AFTER_MS = 2L * 24 * 60 * 60 * 1000
