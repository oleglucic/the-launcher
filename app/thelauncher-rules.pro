# The Launcher: R8 rules for release builds.
# Libraries in use (Koin DSL, SQLDelight, kotlinx.serialization, Coil, Compose) ship their own
# consumer rules; add entries here only when a release build on the TV proves one is missing.

# Keep line numbers so crash logs from the TV stay readable.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
