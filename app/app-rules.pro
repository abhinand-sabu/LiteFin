# FFmpeg's native bridge looks up classes and buffer fields by name.
-keep class io.github.anilbeesetti.nextlib.media3ext.ffdecoder.** { *; }
-keep class androidx.media3.decoder.VideoDecoderOutputBuffer { *; }
-keep class androidx.media3.decoder.SimpleDecoderOutputBuffer { *; }

# Room and WorkManager instantiate their database and persisted workers by name.
-keep class androidx.work.impl.WorkDatabase_Impl { public <init>(); }
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

-keep class dev.litefin.ui.player.CastProvider { public <init>(); }
