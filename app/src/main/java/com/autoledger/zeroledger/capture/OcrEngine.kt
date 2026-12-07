package com.autoledger.zeroledger.capture

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** OCR 抽象：cn flavor 可替换为自训练 TFLite 实现 */
interface OcrEngine {
    suspend fun recognize(bitmap: Bitmap): String
}

/** ML Kit Text Recognition v2 bundled 中文模型：完全离线，不依赖 GMS */
@Singleton
class MlKitOcrEngine @Inject constructor() : OcrEngine {
    override suspend fun recognize(bitmap: Bitmap): String = withContext(Dispatchers.Default) {
        val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        try {
            val image = InputImage.fromBitmap(bitmap, 0)
            val deferred = CompletableDeferred<String>()
            recognizer.process(image)
                .addOnSuccessListener { deferred.complete(it.text) }
                .addOnFailureListener { deferred.completeExceptionally(it) }
            deferred.await()
        } finally {
            // 用完即关，控制常驻内存
            recognizer.close()
        }
    }
}
