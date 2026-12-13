# Keep JNI native bridge methods intact
-keep class com.awengrid.lumospocket.core.LlamaNativeBridge { *; }
-keep class com.awengrid.lumospocket.core.SqliteFts5Native { *; }
-keep interface com.awengrid.lumospocket.core.LlamaTokenCallback { *; }
