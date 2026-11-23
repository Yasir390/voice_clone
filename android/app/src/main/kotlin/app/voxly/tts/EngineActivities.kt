package app.voxly.tts

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import app.voxly.engine.VoxlyEngine

/** Answers Android's "is voice data installed?" check (model ships with the app). */
class CheckVoiceDataActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val installed = VoxlyEngine.get(this).isModelInstalled()
        val data = Intent().apply {
            if (installed) {
                putStringArrayListExtra(TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES, arrayListOf("eng-USA", "eng-GBR", "eng"))
                putStringArrayListExtra(TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES, arrayListOf())
            } else {
                putStringArrayListExtra(TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES, arrayListOf())
                putStringArrayListExtra(TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES, arrayListOf("eng-USA"))
            }
        }
        setResult(
            if (installed) TextToSpeech.Engine.CHECK_VOICE_DATA_PASS else TextToSpeech.Engine.CHECK_VOICE_DATA_FAIL,
            data,
        )
        finish()
    }
}

/** Sample sentence used by Settings → Text-to-speech → "Play". */
class GetSampleTextActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(
            TextToSpeech.LANG_AVAILABLE,
            Intent().putExtra(
                TextToSpeech.Engine.EXTRA_SAMPLE_TEXT,
                "This is Voxly. Natural, private speech that runs entirely on your phone.",
            ),
        )
        finish()
    }
}
