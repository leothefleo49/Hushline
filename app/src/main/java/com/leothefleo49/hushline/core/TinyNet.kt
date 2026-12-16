package com.leothefleo49.hushline.core

import android.content.Context
import org.json.JSONObject
import java.io.InputStream
import kotlin.math.exp

/**
 * Quantized 177 -> 24 (ReLU) -> 5 (sigmoid) multi-label neural network.
 * Weights are stored as int8 with one float scale per layer; at load time they are
 * dequantized once into primitive arrays for allocation-free inference.
 */
class TinyNet private constructor(
    val inputs: Int,
    val hidden: Int,
    val outputs: Int,
    val outputNames: List<String>,
    private val w1: FloatArray,
    private val b1: FloatArray,
    private val w2: FloatArray,
    private val b2: FloatArray,
    val weightBytes: Int,
    val assetBytes: Int,
    val version: Int,
) {
    val parameterCount: Int get() = inputs * hidden + hidden + hidden * outputs + outputs

    /** Returns probabilities in outputNames order. Allocation: one FloatArray of size `outputs`. */
    fun predict(features: FloatArray): FloatArray {
        require(features.size == inputs) { "Expected $inputs features, got ${features.size}" }
        val h = FloatArray(hidden)
        for (j in 0 until hidden) {
            var sum = b1[j]
            var idx = j
            for (i in 0 until inputs) {
                val v = features[i]
                if (v != 0f) sum += v * w1[idx]
                idx += hidden
            }
            h[j] = if (sum > 0f) sum else 0f
        }
        val out = FloatArray(outputs)
        for (o in 0 until outputs) {
            var sum = b2[o]
            var idx = o
            for (j in 0 until hidden) {
                sum += h[j] * w2[idx]
                idx += outputs
            }
            out[o] = sigmoid(sum)
        }
        return out
    }

    fun scores(features: FloatArray): NeuralScores {
        val p = predict(features)
        return NeuralScores(p[0], p[1], p[2], p[3], p[4])
    }

    private fun sigmoid(z: Float): Float {
        val v = z.coerceIn(-30f, 30f)
        return (1.0 / (1.0 + exp(-v.toDouble()))).toFloat()
    }

    companion object {
        const val ASSET_NAME = "tiny_net.json"

        @Volatile
        private var cached: TinyNet? = null

        fun get(context: Context): TinyNet {
            cached?.let { return it }
            synchronized(this) {
                cached?.let { return it }
                val bytes = context.assets.open(ASSET_NAME).use { it.readBytes() }
                val net = parse(bytes)
                cached = net
                return net
            }
        }

        fun parse(bytes: ByteArray): TinyNet {
            val json = JSONObject(String(bytes, Charsets.UTF_8))
            val inputs = json.getInt("inputs")
            val hidden = json.getInt("hidden")
            val names = json.getJSONArray("outputs").let { arr -> (0 until arr.length()).map { arr.getString(it) } }
            val outputs = names.size
            val w1Scale = json.getDouble("w1Scale").toFloat()
            val w2Scale = json.getDouble("w2Scale").toFloat()
            val w1q = json.getJSONArray("w1Q")
            val w2q = json.getJSONArray("w2Q")
            require(w1q.length() == inputs * hidden) { "w1Q size mismatch" }
            require(w2q.length() == hidden * outputs) { "w2Q size mismatch" }
            val w1 = FloatArray(w1q.length()) { i -> w1q.getInt(i) * w1Scale }
            val w2 = FloatArray(w2q.length()) { i -> w2q.getInt(i) * w2Scale }
            val b1 = json.getJSONArray("b1").let { a -> FloatArray(a.length()) { a.getDouble(it).toFloat() } }
            val b2 = json.getJSONArray("b2").let { a -> FloatArray(a.length()) { a.getDouble(it).toFloat() } }
            return TinyNet(
                inputs = inputs,
                hidden = hidden,
                outputs = outputs,
                outputNames = names,
                w1 = w1,
                b1 = b1,
                w2 = w2,
                b2 = b2,
                weightBytes = w1q.length() + w2q.length(),
                assetBytes = bytes.size,
                version = json.optInt("version", 1),
            )
        }

        /** For tests that want to read from an InputStream directly. */
        fun parse(stream: InputStream): TinyNet = parse(stream.use { it.readBytes() })
    }
}
