# The keyboard is tiny; keep everything in our package so reflection-free
# manifest lookups (IME service, settings activity) never break.
-keep class com.quantumkeyboard.** { *; }
