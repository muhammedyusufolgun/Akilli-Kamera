package com.olgun.akillikamera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.mediapipe.framework.image.BitmapImageBuilder
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StartupAndInferenceTest {
    @Test fun opensWithoutStartingCameraOrSpeech() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertFalse(activity.isFinishing)
                assertTrue(activity.findViewById<ViewGroup>(android.R.id.content).childCount > 0)
            }
        }
    }

    @Test fun inferenceLeavesDisplayBitmapUsable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val frame = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
        frame.eraseColor(Color.WHITE)
        Canvas(frame).drawCircle(150f, 110f, 40f, Paint().apply { color = Color.BLUE })
        FrameDetector.create(context).use { detector ->
            repeat(3) {
                detector.find(frame, .45f)
                assertFalse("The UI frame must not be recycled", frame.isRecycled)
                val canvasBitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
                Canvas(canvasBitmap).drawBitmap(frame, 0f, 0f, null)
                assertEquals(Color.WHITE, canvasBitmap.getPixel(0, 0))
                canvasBitmap.recycle()
            }
        }
        frame.recycle()
    }

    @Test fun recordMediaPipeBitmapOwnership() {
        val disposable = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        BitmapImageBuilder(disposable).build().close()
        android.util.Log.i("AkilliKamera", "MPImage.close recycled its source: ${disposable.isRecycled}")
        if (!disposable.isRecycled) disposable.recycle()
    }
}
