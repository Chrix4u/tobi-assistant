# Keep ML Kit and PDFBox entry points. Minification is disabled for the
# pilot release, so these rules are precautionary.
-keep class com.google.mlkit.** { *; }
-keep class com.tom_roush.pdfbox.** { *; }
-dontwarn com.tom_roush.**
