# Denge raporu (simülatör)

`./gradlew :tools:simulator:run --args="1000"` ile üretildi; 1000 oynanış, 24 sn. Nüfus: %30 rastgele oyuncu, %70 sekiz hedefli
oyun tarzı (%25 rastgele seçim gürültüsüyle); her 10 oynanıştan biri Demir Mod. Ayrıntı: `tools/simulator`.

## Son dağılımı

Hedef: her son %1–%40 (gizli Döngü hariç).

| Son | Oynanış | Pay |
| --- | ---: | ---: |
| koruyucu | 181 | 18.1% |
| demir_taht | 85 | 8.5% |
| yukselis | 64 | 6.4% |
| kod_kirici | 191 | 19.1% |
| ozgurluk | 73 | 7.3% |
| vassal | 112 | 11.2% |
| yalniz_avci | 84 | 8.4% |
| hasat | 141 | 14.1% |
| dongu | 69 | 6.9% |

**Sonuç:** dağılım sınırı sağlanıyor.

### Oyun tarzına göre

| Tarz | Oynanış | En sık son | Hedefe ulaşma |
| --- | ---: | --- | ---: |
| demir_taht | 88 | demir_taht (65) | 73.9% |
| dongu | 88 | dongu (69) | 78.4% |
| kod_kirici | 87 | kod_kirici (67) | 77.0% |
| koruyucu | 88 | koruyucu (70) | 79.5% |
| ozgurluk | 87 | ozgurluk (73) | 83.9% |
| rastgele | 300 | hasat (99) | — |
| vassal | 87 | vassal (79) | 90.8% |
| yalniz_avci | 87 | yalniz_avci (57) | 65.5% |
| yukselis | 88 | yukselis (54) | 61.4% |

Kadim istilası (Perde 4 finali) kazanma oranı ve Gün 330 güç oranı (oyuncu ÷ dünya) tarza göre: demir_taht 20.5% ×0.80 · dongu 65.9% ×0.83 · kod_kirici 66.7% ×0.81 · koruyucu 81.8% ×0.81 · ozgurluk 17.2% ×0.85 · rastgele 54.3% ×0.78 · vassal 21.8% ×0.79 · yalniz_avci 46.0% ×0.78 · yukselis 10.2% ×0.74

Hedefe ulaşamayan tarzlarda tutmayan alt koşullar (en sık 3):

- **demir_taht** (15): `HasFlag(flag=lonca_hakimiyeti)` 15
- **dongu** (11): `VarAtLeast(key=kule_kat, value=100)` 10 · `HasFlag(flag=yanki_son_sirri)` 8
- **kod_kirici** (17): `LacksFlag(flag=yanki_silindi)` 10 · `QuestIs(quest=zincir_sessiz_ag, status=DONE)` 7
- **koruyucu** (16): `HasFlag(flag=kadimler_yenildi)` 16 · `ReputationAtLeast(faction=siginak, value=50)` 1
- **ozgurluk** (1): `HasFlag(flag=sistem_cekirdegine_ulasildi)` 1
- **vassal** (4): `VarAtLeast(key=kadim_tehdit, value=70)` 4
- **yalniz_avci** (26): `GradeAtLeast(grade=S)` 14 · `CompanionsAtMost(value=0)` 12 · `HasFlag(flag=uye_yok)` 1
- **yukselis** (25): `QuestIs(quest=zincir_yukselenler, status=DONE)` 22 · `NpcAlive(npc=vahit)` 13

## Seviye eğrisi

| Gün | Dünya seviyesi | Oyuncu p10 | p50 | p90 | Kademe (p50) | NPC ort. (perde sonu) |
| ---: | ---: | ---: | ---: | ---: | --- | ---: |
| 30 | 10 | 8 | 9 | 11 | F | 10 |
| 60 | 29 | 17 | 33 | 42 | E |  |
| 90 | 43 | 40 | 73 | 92 | D |  |
| 120 | 62 | 58 | 88 | 113 | D |  |
| 150 | 91 | 82 | 112 | 125 | C |  |
| 180 | 132 | 132 | 171 | 186 | C | 34 |
| 210 | 193 | 186 | 270 | 337 | B |  |
| 240 | 282 | 259 | 366 | 409 | B |  |
| 270 | 411 | 331 | 476 | 550 | A |  |
| 300 | 599 | 434 | 634 | 748 | A |  |
| 330 | 874 | 469 | 736 | 805 | A | 52 |
| 360 | 874 | 566 | 1086 | 1393 | S |  |
| 365 | 874 | 566 | 1086 | 1393 | S | 60 |

## OP MC ölçüleri

- **Hakimiyet evresi payı** (Gün 31+'de oyuncu seviyesinin dünya seviyesine eşit ya da üstünde olduğu günler): ortalama 72.6% (hedef %60+; sağlanıyor).
- **Ezme payı** (kazanılan savaşların tek satırla çözülen kısmı): ortalama 19.7%.
- **Perde başına oyuncu / NPC güç farkı** (oyuncu seviyesi p50 ÷ ana NPC'lerin ortalama seviyesi; en güçlü NPC ortalaması):
  - Gün 30: ×0.9 (en güçlü NPC ortalaması Sv. 14)
  - Gün 180: ×5.0 (en güçlü NPC ortalaması Sv. 46)
  - Gün 330: ×14.2 (en güçlü NPC ortalaması Sv. 71)
  - Gün 365: ×18.4 (en güçlü NPC ortalaması Sv. 96)
- **Kule:** ortalama en yüksek kat 94; 100'e ulaşan 75.0%.

### Zaman içinde Dikkat

| Gün | p10 | p50 | p90 |
| ---: | ---: | ---: | ---: |
| 30 | 7 | 28 | 54 |
| 60 | 0 | 26 | 65 |
| 90 | 0 | 50 | 81 |
| 120 | 0 | 27 | 50 |
| 150 | 0 | 5 | 32 |
| 180 | 0 | 16 | 46 |
| 210 | 33 | 69 | 92 |
| 240 | 9 | 60 | 92 |
| 270 | 11 | 63 | 94 |
| 300 | 0 | 72 | 92 |
| 330 | 0 | 11 | 29 |
| 360 | 20 | 66 | 88 |
| 365 | 20 | 66 | 88 |

### Öz Kristali ekonomisi

- **İsteğe bağlı ödeme seçenekleri (`oz_kristali_min`):** karşılaşılan 22296, yetersiz bakiyeyle kilitli 2453 (11.0%; geri dönüş eşiği <%50, DECISIONS #167).

| Gün | p10 | p50 | p90 |
| ---: | ---: | ---: | ---: |
| 30 | 4 | 10 | 17 |
| 60 | 9 | 31 | 74 |
| 120 | 64 | 146 | 203 |
| 180 | 201 | 312 | 376 |
| 270 | 412 | 674 | 804 |
| 365 | 554 | 1003 | 1161 |

## Ölüm oranları

- Normal mod: oynanış başına ortalama 0.00 ölüm (kayıt noktasına dönüş); en az bir ölüm 0.0%; p90 0.
- Demir Mod: 100 oynanış; ölümle Hasat 0.0%. (Simülatörde haddini aşan, bilerek her şeyi açığa vuran bir tarz yok: Demir Mod ölümleri hikaye savaşı ve bosslardan gelir.)
- Savaş: oynanış başına ortalama 320; yere düşülen (yazılmış yenilgi ya da bayılma) 10.2%; İkinci Şans kullanan oynanış 0.0%.
- Bitmeyen oynanış: 0.

## Kapsam

- Oynanış başına görülen olay: ortalama 397.
- Hiç görülmeyen olay: 5 / 526: `atlama_meslek`, `bildirim_goz`, `bildirim_kapi`, `bildirim_rakip`, `hasat_vakti`. *(tamamı yapısal: `atlama_meslek` kapalı meslek sistemi, `bildirim_*` oturum dışı Android bildirimi, `hasat_vakti` Gün 365 yedek güvenlik ağı)*
- En nadir 10 olay: `elif_yoldas_darbe` 1.5%, `kaya_soguk_firin` 5.0%, `thessar_kirik_muhur` 5.8%, `bl15_us_beyaz_kapi` 5.9%, `sb14_mert_salon` 7.3%, `yozlasma_75` 8.2%, `p3_firtina_olcucu` 8.3%, `yozlasma_50` 10.0%, `bl15_pk_kamp_aras` 11.0%, `fener_yavrulari` 12.9%.
- En sık 10 olay: `esik_rakip` 100.0%, `son_karar` 100.0%, `p4_siralama_zirvesi` 100.0%, `p4_son_kapi` 100.0%, `cekirdege_yol` 100.0%, `kadim_istilasi` 100.0%, `fraksiyon_son_pozisyon` 100.0%, `perde4_acilis` 100.0%, `bl13_kd_bekci` 100.0%, `kule_kat_10` 100.0%.
- Bitiş seviyesi: p10 566, p50 1086, p90 1393.
