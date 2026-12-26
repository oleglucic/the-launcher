# The Launcher: R8 rules for release builds.
# Libraries in use (Koin DSL, SQLDelight, kotlinx.serialization, Coil, Compose) ship their own
# consumer rules; add entries here only when a release build on the TV proves one is missing.

# Keep line numbers so crash logs from the TV stay readable.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Our classes and every kind of error keep their names, so the reports say where and what
# ("IOException@hero.HeroRepository.a:12", not "z91"). Methods are shortened; the build's
# mapping file, kept beside the APK, turns them back (reports-worker/read-reports.py).
-keepnames class app.thelauncher.**
-keepnames class * extends java.lang.Throwable
