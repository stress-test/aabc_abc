package com.example.pianobot

/** Đổi tần số lấy mẫu kiểu "trung bình theo diện tích" (lọc hộp), xử lý từng mẫu một. */
class StreamResampler(inRate: Int, outRate: Int, private val sink: (Float) -> Unit) {
    private val r = inRate.toDouble() / outRate
    private var acc = 0.0
    private var filled = 0.0

    fun push(x: Float) {
        var left = 1.0
        while (left > 1e-12) {
            val take = minOf(r - filled, left)
            acc += x * take
            filled += take
            left -= take
            if (filled >= r - 1e-12) {
                sink((acc / r).toFloat())
                acc = 0.0
                filled = 0.0
            }
        }
    }
}

class FloatBuf(cap: Int = 1 shl 20) {
    private var a = FloatArray(cap)
    var size = 0
        private set
    fun add(x: Float) {
        if (size == a.size) a = a.copyOf(a.size * 2)
        a[size++] = x
    }
    fun toArray(): FloatArray = a.copyOf(size)
}
