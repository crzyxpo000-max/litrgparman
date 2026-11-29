# Yükseliş Protokolü — R8 kuralları (Aşama 9).
# Motor (engine) yansıma kullanmaz; kayıtlar JsonElement API'siyle elle okunur (kotlinx.serialization derleyici
# eklentisi yok). Uygulama çalışırken YAML okumaz: içerik derleme zamanında `content.bin`'e derlenir ve tohum koşulları
# JSON olarak çözülür. Bu yüzden kaml / snakeyaml korunmaz; R8 kullanılmayan kısmı atar.
-dontwarn org.snakeyaml.engine.**
-dontwarn it.krzeminski.snakeyaml.engine.**

# kotlinx.serialization JSON (JsonElement API'si)
-keep class kotlinx.serialization.json.** { *; }
-dontwarn kotlinx.serialization.**

# Hata ayıklama: yığın izlerinde satır numaraları kalsın.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
