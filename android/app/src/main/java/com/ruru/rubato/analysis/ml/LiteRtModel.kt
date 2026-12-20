package com.ruru.rubato.analysis.ml

import android.content.res.AssetManager
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.TensorBuffer
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * LiteRT 2.5.0 包一層（D-42）：從 assets 載入，只用 CPU（XNNPACK），執行緒 min(4, 核心數 − 1)、至少 1，留一個核給畫面。
 * 一個 float 輸入，輸出讀回 float 陣列。不是 thread-safe；用完要 [close] 釋放原生記憶體。
 */
internal interface LiteRtModel : AutoCloseable {
    val outputCount: Int

    fun run(values: FloatArray)

    fun output(index: Int): FloatArray

    companion object {
        fun cpuThreads(cores: Int = Runtime.getRuntime().availableProcessors()): Int = (cores - 1).coerceIn(1, 4)

        /**
         * `CompiledModel`（D-42 選的 API），依順序接第 0 個 signature 的輸入輸出。
         * 只給輸入輸出形狀固定的模型用（YAMNet）：形狀有 −1 的模型，2.5.0 在 CPU 上輸出不會寫進 buffer（全是 0）。
         */
        fun compiled(assets: AssetManager, path: String, threads: Int): LiteRtModel {
            val options = CompiledModel.Options(Accelerator.CPU).apply {
                cpuOptions = CompiledModel.CpuOptions(numThreads = threads)
            }
            val model = CompiledModel.create(assets, path, options)
            try {
                val inputs = model.createInputBuffers()
                require(inputs.size == 1) { "$path has ${inputs.size} inputs" }
                return Compiled(model, inputs[0], model.createOutputBuffers())
            } catch (e: Throwable) {
                model.close()
                throw e
            }
        }

        /**
         * 同一個 LiteRT 套件裡的 `Interpreter`，依 signature 的名字接輸入輸出。
         * Basic Pitch 的 `nmp.tflite` 批次維度是 −1，`CompiledModel` 2.5.0 跑不出結果（見 [compiled]），改用這個。
         */
        fun interpreter(
            assets: AssetManager,
            path: String,
            signature: String,
            inputName: String,
            outputNames: List<String>,
            threads: Int,
        ): LiteRtModel {
            val bytes = assets.open(path).use { it.readBytes() }
            val modelBuffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes)
            modelBuffer.rewind()
            val interpreter = Interpreter(modelBuffer, Interpreter.Options().setNumThreads(threads))
            try {
                val outputs = outputNames.map { name ->
                    val tensor = interpreter.getOutputTensorFromSignature(name, signature)
                    ByteBuffer.allocateDirect(tensor.numBytes()).order(ByteOrder.nativeOrder())
                }
                return Interpreted(interpreter, modelBuffer, signature, inputName, outputNames, outputs)
            } catch (e: Throwable) {
                interpreter.close()
                throw e
            }
        }
    }
}

private class Compiled(
    private val model: CompiledModel,
    private val input: TensorBuffer,
    private val outputs: List<TensorBuffer>,
) : LiteRtModel {
    override val outputCount: Int get() = outputs.size

    override fun run(values: FloatArray) {
        input.writeFloat(values)
        model.run(listOf(input), outputs)
    }

    override fun output(index: Int): FloatArray = outputs[index].readFloat()

    override fun close() {
        input.close()
        outputs.forEach { it.close() }
        model.close()
    }
}

private class Interpreted(
    private val interpreter: Interpreter,
    // Interpreter 執行期間要一直留著模型的 buffer
    @Suppress("unused") private val modelBuffer: ByteBuffer,
    private val signature: String,
    private val inputName: String,
    private val outputNames: List<String>,
    private val outputs: List<ByteBuffer>,
) : LiteRtModel {
    private var input: ByteBuffer? = null

    override val outputCount: Int get() = outputs.size

    override fun run(values: FloatArray) {
        val buffer = input?.takeIf { it.capacity() == values.size * 4 }
            ?: ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).also { input = it }
        buffer.clear()
        buffer.asFloatBuffer().put(values)
        outputs.forEach { it.clear() }
        interpreter.runSignature(mapOf(inputName to buffer), outputNames.zip(outputs).toMap(), signature)
    }

    override fun output(index: Int): FloatArray {
        val buffer = outputs[index]
        buffer.rewind()
        return FloatArray(buffer.capacity() / 4).also { buffer.asFloatBuffer().get(it) }
    }

    override fun close() = interpreter.close()
}