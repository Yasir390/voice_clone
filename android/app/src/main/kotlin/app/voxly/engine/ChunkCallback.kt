package app.voxly.engine

/**
 * Streaming callback handed to sherpa-onnx.
 *
 * Must be a real class (not a Kotlin lambda): the native layer looks up the exact
 * method `invoke([F)Ljava/lang/Integer;` via JNI. Kotlin 2.x compiles lambdas with
 * invokedynamic, whose synthetic classes only expose the erased `invoke(Object)`,
 * which makes the lookup fail and aborts the process. Kept by proguard-rules.pro.
 *
 * Return 1 to continue generation, 0 to stop.
 */
class ChunkCallback(
    private val isCancelled: () -> Boolean,
    private val onChunk: (FloatArray) -> Unit,
) : Function1<FloatArray, Int> {

    @Volatile var cancelled = false
        private set
    var samples = 0L; private set
    var chunks = 0; private set
    private var firstAt = 0L

    fun firstChunkMs(start: Long) = if (firstAt == 0L) -1 else firstAt - start

    override fun invoke(samples: FloatArray): Int {
        if (isCancelled()) { cancelled = true; return 0 }
        if (firstAt == 0L) firstAt = android.os.SystemClock.elapsedRealtime()
        this.samples += samples.size
        chunks++
        onChunk(samples)
        if (isCancelled()) { cancelled = true; return 0 }
        return 1
    }
}
