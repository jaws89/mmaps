# MMaps – regole per R8 (lo strumento che toglie il codice non usato).

# Voce: sherpa-onnx usa nomi di classi e campi dal codice nativo (JNI): non toccarli.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# I nostri dati (percorsi) letti e scritti come JSON.
-keep class it.mmaps.app.** { *; }

# Database (Supabase) e rete (Ktor): teniamo tutto, per sicurezza.
-keep class io.github.jan.supabase.** { *; }
-keep class io.ktor.** { *; }
-keepclassmembers class kotlinx.serialization.** { *; }

# Classi che alcune librerie citano ma che su Android non ci sono.
-dontwarn org.slf4j.**
-dontwarn java.lang.management.**
-dontwarn javax.naming.**
-dontwarn io.ktor.**
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
