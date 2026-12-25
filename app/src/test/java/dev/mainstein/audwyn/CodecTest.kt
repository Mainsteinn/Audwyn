package dev.mainstein.audwyn

import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothCodecStatus
import android.bluetooth.BluetoothCodecType
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.mainstein.audwyn.bt.CodecInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The codec tag, with Android's own classes. Phones have codecs that Android doesn't. */
@RunWith(AndroidJUnit4::class)
class CodecTest {
    private fun status(type: BluetoothCodecType?, rate: Int = BluetoothCodecConfig.SAMPLE_RATE_96000, quality: Long = 0) = BluetoothCodecStatus.Builder().setCodecConfig(
        BluetoothCodecConfig.Builder().setExtendedCodecType(type).setSampleRate(rate).setBitsPerSample(BluetoothCodecConfig.BITS_PER_SAMPLE_24).setCodecSpecific1(quality).build(),
    ).build()
    private fun type(number: Int, id: Long, name: String) = BluetoothCodecType::class.java
        .getDeclaredConstructor(Int::class.java, Long::class.java, String::class.java).newInstance(number, id, name)

    @Test @Config(sdk = [35]) fun aPhonesOwnCodecKeepsItsName() {
        val lhdc = CodecInfo.from(status(type(9, 0x4c35053affL, "LHDC V5")))!!
        assertEquals("LHDC V5", lhdc.label)
        assertEquals("96 kHz / 24-bit", lhdc.detail)
        assertEquals(R.string.codec_about_other, lhdc.about)
        // Some phones gave aptX Adaptive the number that Android later gave to LC3.
        val adaptive = CodecInfo.from(status(type(5, 0xad00d700ffL, "aptX Adaptive")))!!
        assertEquals("aptX Adaptive", adaptive.label)
        assertEquals(R.string.codec_about_other, adaptive.about)
    }

    @Test @Config(sdk = [35]) fun androidsOwnCodecsStayAsTheyWere() {
        val ldac = CodecInfo.from(status(type(4, BluetoothCodecType.CODEC_ID_LDAC, "LDAC"), quality = 1000))!!
        assertEquals("LDAC · 990 kbps", ldac.label)
        assertNull(ldac.title)
        // Under another number it is still LDAC.
        assertEquals(ldac, CodecInfo.from(status(type(7, BluetoothCodecType.CODEC_ID_LDAC, "LDAC"), quality = 1000)))
        for ((n, name) in listOf("SBC", "AAC", "aptX", "aptX HD").withIndex()) assertEquals(n to name, CodecInfo.from(status(type(n, 0, name)))!!.let { it.type to it.name })
    }

    /** Before Android 15 only the description has the name. */
    class Old(private val number: Int, private val text: String) {
        fun getCodecConfig() = this
        fun getCodecType() = number
        fun getSampleRate() = 2
        fun getBitsPerSample() = 1
        fun getCodecSpecific1() = 0L
        override fun toString() = text
    }

    @Test @Config(sdk = [28]) fun olderPhonesDescribeIt() {
        val int = Int::class.java; val long = Long::class.java
        val real = BluetoothCodecConfig::class.java.getDeclaredConstructor(int, int, int, int, int, long, long, long, long).newInstance(3, 0, 2, 2, 2, 0L, 0L, 0L, 0L)
        assertEquals(true, real.toString().startsWith("{codecName:aptX HD,mCodecType:3,"))
        fun of(number: Int, name: String) = CodecInfo.from(Old(number, "{codecName:$name,mCodecType:$number,mCodecPriority:0}"))!!
        assertEquals("LHDC V3", of(10, "LHDC V3").label)
        assertEquals("aptX HD · 576 kbps", of(3, "aptX-HD").label)
        assertEquals("aptX Adaptive", of(4, "aptX Adaptive").label)
        // No name after all: the number has to do.
        assertEquals(5, of(5, "UNKNOWN CODEC(5)").type)
        assertEquals("LC3", of(5, "UNKNOWN CODEC(5)").name)
        assertEquals("Codec 9", CodecInfo.from(Old(9, "?"))!!.name)
    }
}
