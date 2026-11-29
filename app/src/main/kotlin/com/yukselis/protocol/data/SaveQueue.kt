package com.yukselis.protocol.data

import android.util.Log
import com.yukselis.engine.core.WorldState
import com.yukselis.engine.save.SaveManager
import com.yukselis.engine.save.SlotInfo
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

private const val TAG = "Yukselis"

/**
 * Kayıt G/Ç'sinin tek sıralı kuyruğu (uygulama ömrünce yaşar; ViewModel'in kapsamına bağlı değildir).
 *
 * - Bütün kayıt okuma/yazmaları [dispatcher] üzerinde, kuyruğa girdikleri sırayla çalışır: bir yükleme, kendisinden önce
 *   istenmiş otomatik kayıt yazılmadan dosyayı okumaz.
 * - Otomatik kayıt birleştirilir: bekleyen tek bir durum tutulur, yenisi eskisinin yerine geçer. Hızlı otomatik savaş
 *   kuyruğu şişiremez; diske her zaman en son durum yazılır.
 * - Yazma işleri [launch] ile uygulama kapsamında çalışır: ekran kapanırken (onStop, ViewModel temizliği) istenen son
 *   kayıt düşmez.
 */
class SaveQueue(private val saves: SaveManager) {
    @OptIn(ExperimentalCoroutinesApi::class)
    val dispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private class Pending(val state: WorldState, val onSaved: (SlotInfo) -> Unit)

    private val pending = AtomicReference<Pending?>(null)

    /** En son durumu otomatik kayda yazar; yazılmamış önceki istek varsa onun yerine geçer. */
    fun autosave(state: WorldState, onSaved: (SlotInfo) -> Unit = {}) {
        pending.set(Pending(state, onSaved))
        scope.launch {
            // Bu işten önce kuyruğa giren bir iş bekleyeni yazmış olabilir: o zaman yapacak şey yoktur.
            val p = pending.getAndSet(null) ?: return@launch
            runCatching { p.onSaved(saves.autosave(p.state)) }.onFailure { Log.e(TAG, "Otomatik kayıt yazılamadı", it) }
        }
    }

    /** Sıralı, iptal edilmeyen kayıt işi (kayıt noktası, operasyon öncesi, elle kayıt). */
    fun launch(block: () -> Unit) {
        scope.launch { runCatching(block).onFailure { Log.e(TAG, "Kayıt işi başarısız", it) } }
    }
}
