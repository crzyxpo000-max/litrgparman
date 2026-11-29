# DEVIR — Yükseliş Protokolü / Ascension Protocol

Yazıldığı gün: 2026-11-27. Dal: `main`; son push edilen commit `33211f2`. Kod incelemesi düzeltmeleri (#197–#208) çalışma ağacında, commit bekliyor.
Çalışma ağacı: `art/*.jpg` (7 dosya) izlenmiyor, bilinçli olarak depoya girmedi.

Bu dosya bir özet ve yol haritasıdır. Ayrıntının kaynağı: `CLAUDE.md` (kurallar; `AGENTS.md` yalnız ona yönlendirir), `docs/PROGRESS.md` (kutu kutu durum),
`docs/DECISIONS.md` (#1–#208), `docs/UI_REVIEW.md`, `docs/INCELEME_AKIS.md`, `docs/STORY_FLOW.md`, `docs/BALANCE.md`.

## 1. Şu anki durum

- Oyun baştan sona oynanıyor: prolog, 18 bölüm (4 perde), 9 son, New Game+, başlık Arşivi. Tamamen çevrimdışı, iki dilli (TR / EN-NA).
- Aşama 0–7 ve 9 bitti (Aşama 8 kaldırıldı). Üstüne "oyuncu gözüyle inceleme" ve **Paket 1–9** tamamlandı (`UI_REVIEW.md` P0/P1/arayüz P2 sıfırlandı). Paket 6–9'u başka bir model yaptı; hepsi gözden geçirildi ve bulunan sorunlar düzeltildi (#194–#196).
- Tüm doğrulama adımları geçti (`:engine:validateContent`, `:engine:test`, `:tools:uslup:test`, `:tools:simulator:test`, `assembleDebug`, `lint`).
- Denge (1000 oynanış, `docs/BALANCE.md`): hakimiyet **%72,6** (hedef %60+), sonlar **%6,4–%19,1** (hedef %1–%40), kristal kilitlenme **%11,0** (hedef <%50).
- Yayın için bekleyen, kullanıcıda: imzalama anahtarı (`keystore.properties`) ve Google Play Console.

## 2. Yapılanlar (son dönem, eskiden yeniye)

| Commit | İş | Kararlar |
| --- | --- | --- |
| `8f4abe6` | Oyuncu gözüyle inceleme (`docs/INCELEME_AKIS.md`) ve **Paket 1: hikaye kopuklukları**. Susturulmuş Yankı kuralı (`WorldState.hasFlag`), Bölüm 7–11 düğüm düzeltmeleri. | #151–#155 |
| `c9cb51b` | **Paket 2: ilk saat.** Günlük Görev cezası kurallı (ilk 3 gün deneme, yalnız üs/kampta), infaz yalnız boss/zeki düşmanda, ödüller zafer kartında, operasyon onay penceresi, kendini açan arayüz, biten bölümün boş günleri kendiliğinden geçer. | #156–#160 |
| `fde916d` | **Paket 3: ritim.** Varış sahnesi yalnız ilk ziyarette, yolculuk eylem harcamaz, Perde 1'de el 2 kart, dünya seviyesi rampası (Gün 30–50), 6 yeni Perde 1 keşif olayı. | #161–#165 |
| `1286940` | **Paket 4: sistem çıkarma.** Meslek/üretim ve Kredi kapalı (kod duruyor, `Progression.*_ENABLED`), Öz Kristali tek para birimi (`oz_kristali_min` koşulu), Yozlaşma Dikkat'e katıldı, Ordu ve Bilgi günlüğü ilk kullanımda kalıcı açılır. | #166–#169 |
| `14ffe74` | **Paket 5: arayüz incelemesi** (`docs/UI_REVIEW.md`, 4 P0 · 18 P1 · 19 P2) ve seçilen düzeltmeler: onay pencereleri (yeni oyun, kaydet, yükle), geri tuşu, seçenekler metnin altında, "Diğer seçenekler" katlaması, üs eylem çubuğu, büyük yazı tavanları. | #170–#172 |
| `7b8d445` | **Paket 5, kalan P1'ler:** bölüm açılış/kapanış kartı, tam ekran son, TR terimler ("Nefes", "Görevler"), eşya açıklamaları, anahtar satırları, paralel içerik ayrıştırma. | #173–#176 |
| `9ba8b70` | **Final dengesi:** Vali savaşının destekleri yüzdeli (`@oyuncu-10%`), simülatör botu savaşın arkasındaki sahneyi görür. | #177–#178 |
| `b512faf` | README güncellendi. | — |
| `159c7f8` | **Paket 6: açılış hızı, kayıt güvenliği ve ilk saat arayüzü.** İkili içerik önbelleği (`content.bin`, soğuk yükleme 1570 → 61 ms), `onceki` oturum kaydı, 7 yeni kendini açan gösterge, `2.0x` yazı ölçeği ve 48dp hedef düzeltmeleri, `AGENTS.md`. | #179–#182 |
| `dd67b2f` | **Paket 7: savaş hissi, bosslar, final ve Arşiv.** Ekransız anında Ezme, boss faz çentikleri ve `★ Zaaf` vurgusu, hızlı otomatik savaş, kademeli epilog, bölüm kapanış özetleri, başlık Arşivi, katmanlı titreşim. | #183–#186 |
| `9f6da2c` | **Paket 8: denge, kristal telemetrisi ve yaşayan dünya.** Öz Kristali telemetrisi (%11,3 kilitlenme), Perde 2 açılış savaşları ve Perde 3–4 `@oyuncu±n%` ölçeklemeleri, `elif_yoldas_darbe` erişilebilirliği, zaman atlama bültenleri ve NG+ (`yeni_dongu`) Yankı fısıltıları. | #187–#190 |
| `8fb5273` | **Paket 9: arayüz P2 kapanış turu.** Kayıtlar vurgusu (`B6`), Yetenekler ipucu (`B7`), kartlı Görevler (`C7`), ortadan iki yönlü Ahlak çubuğu (`D3`), perde gruplu Harita ve "Taşmak üzere" (`D4`), Evrim `Şimdi:` / `Her seviye:` (`D5`), Yenilgi bandı (`E5`), TR `Can`/`Yoldaşlar` (`F3`/`F4`), başlık yükleme göstergesi (`F6`). | #191–#193 |
| `0019dba` | **Paket 6–9 incelemesi ve düzeltmeler.** Lisans metinleri yeniden APK'da (`src/main/assets` pakete girmiyordu), YAML yedek yolu kaldırıldı, Tehlike göstergesi motor sayaçlarına bağlı, `evrim_simdi` zorunlu Sistem metni, Arşiv gerçek oyuncu adını kullanır, TR üst şeritte "Mana", `AGENTS.md` yalnız `CLAUDE.md`'ye yönlendirir. Elif'in ikinci teklifi açık retten sonra gelmez (`elif_yoldas_red`); Perde 3–4'ün 14 ilk deneme başvurusu eski değerlerinde; 12 TR/EN üslup düzeltmesi. | #194–#196 |
| (commit bekliyor) | **Kod incelemesi: hata ve hız düzeltmeleri.** Beş alanda inceleme, yaklaşık 45 bulgunun tamamı düzeltildi, 80 yeni test. Savaş (Konuş/Kaç sınırları, ölçekli zarlar, sersemleme, hafıza tavanı), dünya (bölüm çağrısı, üs kapıları, sakin günler, rastgelelik sırası), NPC (giden NPC), hikaye (savaşta Çanta, geçmiş sadakati, Dikkat eşikleri), kayıt (kuyruk, atomik yazma, kayıt noktası), arayüz (çift dokunuş, tembel görünümler, daktilo), içerik doğrulama (bilinmeyen anahtar hata). | #197–#208 |

Bu dönemde eklenen araçlar:

- `./gradlew :tools:simulator:fixtures --args="build/ui-fixtures 11"`: bir oynanışı simüle edip 61 anın kaydını üretir (ilk savaş, boss, infaz, sınıf teklifi, brifing, çok seçenekli sahne, son).
- `tools/qa/ui/`: `cap.py` (emülatörde koşul kurar, kayıt yükler, metne göre dokunur, görüntü alır), `s_all.py` (tüm ekranlar, bir koşul), `s_flow.py` (akış denetimleri), `s_a11y.py` (dokunma hedefi ve etiket ölçümü), `s_p1.py`, `s_confirm.py`, `s_sheet.py`, `s_shrink.py`. Pillow gerekir (`python -m pip install pillow`).
- `docs/ui-review/`: yaklaşık 680 görüntü, yaklaşık 30 MB. Ad biçimi `<ekran>__<dil>_<boyut>_<tema>_<yazı>[_sonra].png`.

## 3. Yarım kalanlar ve bilinen açıklar

Öncelik sırasıyla. Hiçbiri derlemeyi ya da oynanışı engellemiyor.

**Arayüz (`docs/UI_REVIEW.md`)**

- **B5, cihaz ölçümü:** `content.bin` ikili önbelleği (#179) masaüstünde soğuk yüklemeyi 1570 ms → 61 ms'ye indirdi; release derlemesinde gerçek Android cihazda henüz ölçülmedi.
- **A6, yapılmadı:** 6–8 görünür seçenekli 21 sahne içerik düzeyinde kademelendirilmedi (liste raporda). Katlama bu sahnelerde çalışıyor.
- `UI_REVIEW.md` kapsamındaki tüm P0, P1 ve arayüz P2 maddeleri (Paket 5–9) kapatıldı.
- TalkBack gerçek okuyucuyla hiç dinlenmedi; etiketler yalnız erişilebilirlik ağacından ölçüldü.

**Kod incelemesi sonrası elle denenecekler (#206–#208)**

- Release derlemesi cihazda: açılış, bir tohum olayı (kaml `-keep` kuralları kalktı; yalnız derlendi).
- Hızlı otomatik savaş, ardından uygulamayı hemen kapat: Devam son turdan sürmeli.
- Döndürme / koyu tema geçişi: stat dağıtımı ve onay penceresi, operasyon onayı, zaman atlama, kapılar, yolculuk açıkken.
- Çift dokunuş: `devam`/`tamam` zinciri, üs eylemi, stat onayı.
- Savaş ortasında kaydet, sonra yükle ve öl: "Kayıt noktasına dön" yuvanın anına dönmeli; kayıt noktası yokken ölüm ekranındaki mesaj.
- Bildirimden açılış (soğuk ve oyun açıkken); geç oyunda Daha fazla sekmesinin açılış hızı.
- Daktilo: her yazı boyutunda, "Metni hemen göster" ve hareket azaltma ile.

**Denge ve oynanış**

- **Perde 3–4 final bosslarının ilk deneme zorluğu elle oynanmadı (#195).** İlk denemeler `@oyuncu+N` (fiilen eşit seviye); fazla kolay bulunursa küçük bir yüzde (≤ +3%) ölçülerek eklenir.
- `elif_yoldas_darbe` 1000 oynanışın yalnız %0,9'unda görülüyor (#194); daha sık istenirse Konsey teklifinin tohum koşullarına bakılır.
- Sv. 700'ün altında istilaya gelen oyuncu Vali'yi nadiren yeniyor; neden ölçülmedi. İstila emülatörde elle oynanmadı.
- Kristal ekonomisi (#187): erken oyunda kıtlık sağlıklı (Gün 30 p50: 10, Gün 60: 31; kilitlenme %11,0 < %50), ancak üretim kapalıyken (#166) geç oyunda bakiye birikiyor (Gün 180 p50: 312, Gün 365: 1003).
- Kabul edilmiş riskler: Bölüm 16–18 taşma satırları hiç tetiklenmiyor (#140); bedava yolculukla el tazeleme (#162).

**Kod temizliği (zararsız)**

- Kapatılan sistemlerin metinleri ve alanları duruyor (`Progression.*_ENABLED` ile geri açılabilir): `professions.yaml`, `system.yaml` içindeki `kredi` / `yozlasma` / `meslek_*`, `strings.xml` içindeki `currency_line`, `no_profession`, `help_corruption*`, `status_corruption`.

## 4. Sıradaki adımlar (önerilen sıra)

1. **Yayın hazırlığı (kullanıcı):** keystore oluştur, `keystore.properties` yaz, `./gradlew bundleRelease`, Play Console kaydı. Mağaza görselleri için `art/*.jpg` karar bekliyor (depoya girecek mi).
2. **Release derlemesini gerçek cihazda dene:** `content.bin` ile açılış süresi, R8 sonrası çökme var mı, TalkBack dinlemesi.
3. **Elle oynanış turu:** Bölüm 1–3, Perde 3–4 final bossları (ilk deneme zorluğu, #195) ve Kadim istilası, emülatörde ya da cihazda.
4. **İçerik (isteğe bağlı):** A6'daki 21 sahneyi kademelendir (`/olay-yaz` kurallarıyla, `tr-editor` ve `en-localizer` incelemesi); geç oyun için isteğe bağlı kristal harcama yerleri.

## 5. Çalışma düzeni ve ortam

- Kurallar `CLAUDE.md`'de; her paketin sonunda: `scripts/check.sh` geçer, simülatör 1000 oynanış (hakimiyet %60+, sonlar %1–%40), GDD / CLAUDE.md / DECISIONS / PROGRESS güncellenir, commit atılır.
- Kullanıcı tercihleri: hikaye kalitesinden kısılmaz; içerik ve QA işinde paralel alt ajan; aynı klasörde iki yazar olmaz (worktree); paket başında kısa plan ve onay.
- JDK: `export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"`. adb: `C:/Users/alpar/AppData/Local/Android/Sdk/platform-tools`. Emülatör: `Medium_Phone_API_36.0`.
- Betik ipuçları (Windows / Git Bash): uzun Python'u dosyaya yazıp `python -X utf8 dosya.py < /dev/null` ile çalıştır; CRLF dosyalarda satır sonunu koru (`chapters.yaml`, `events/08–09`, `docs/*.md` çoğu); `tools/qa/ui` koşuları ekran boyutunu değiştirir, iş bitince `wm size reset; wm density reset; settings put system font_scale 1.0`.
