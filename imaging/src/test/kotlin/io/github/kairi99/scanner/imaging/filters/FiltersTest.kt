// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging.filters

import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Test
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc
import java.util.Random

class FiltersTest {

    init {
        nu.pattern.OpenCV.loadLocally()
    }

    private val W = 600
    private val H = 800
    private val paper = 225.0
    private val textLevel = 40.0

    /** Word-like dark bars, in rows. Also the areas the readability check looks at. */
    private val words: List<Rect> = buildList {
        for (row in 0 until 10) {
            var x = 40
            while (x < 540) {
                val w = 30 + (row * 7 + x) % 40
                if (x + w > 560) break
                add(Rect(x, 40 + row * 24, w, 10))
                x += w + 12
            }
        }
    }
    private val photoRect = Rect(40, 330, 250, 170)
    private val colourRect = Rect(330, 330, 230, 80)
    private val emptyPaper = Rect(40, 700, 500, 60)
    private val shadowSpot = Rect(380, 620, 180, 140) // background only, in the dark corner of the shadow page

    private fun scaled(m: Mat, f: Double): Mat = Mat().also { Core.multiply(m, Scalar(f, f, f), it) }

    /** Paper with text lines, a coloured block, a photo-like gradient area and sensor noise, from a fixed seed. */
    private fun basePage(shadow: Boolean): Mat {
        val img = Mat(H, W, CvType.CV_8UC3, Scalar(paper, paper - 3, paper - 6))
        for (r in words) Imgproc.rectangle(img, r.tl(), Point(r.x + r.width - 1.0, r.y + r.height - 1.0), Scalar(textLevel, textLevel, textLevel), Imgproc.FILLED)
        Imgproc.rectangle(img, colourRect.tl(), Point(colourRect.x + colourRect.width - 1.0, colourRect.y + colourRect.height - 1.0), Scalar(40.0, 60.0, 200.0), Imgproc.FILLED)
        for (y in 0 until photoRect.height) for (x in 0 until photoRect.width) {
            val t = x / photoRect.width.toDouble()
            val s = 0.5 + 0.5 * Math.sin(y / 17.0 + x / 41.0)
            img.put(photoRect.y + y, photoRect.x + x, 40 + 150 * t * s, 70 + 90 * s, 190 - 120 * t)
        }
        val f = Mat()
        img.convertTo(f, CvType.CV_32FC3)
        img.release()
        if (shadow) {
            val ramp = Mat(H, W, CvType.CV_32FC3)
            for (y in 0 until H) for (x in 0 until W) {
                val v = 1.0 - 0.45 * (x + y) / (W + H)
                ramp.put(y, x, v, v, v)
            }
            Core.multiply(f, ramp, f)
            ramp.release()
        }
        val rnd = Random(1234)
        val noise = Mat(H, W, CvType.CV_32FC3)
        val buf = FloatArray(W * H * 3) { (rnd.nextGaussian() * 3).toFloat() }
        noise.put(0, 0, buf)
        Core.add(f, noise, f)
        val out = Mat()
        f.convertTo(out, CvType.CV_8UC3)
        f.release(); noise.release()
        return out
    }

    private inline fun withPages(block: (Map<String, Mat>) -> Unit) {
        val plain = basePage(false)
        val shadowed = basePage(true)
        val dark = scaled(shadowed, 0.45)
        val pages = linkedMapOf("plain" to plain, "shadow" to shadowed, "dark" to dark)
        try { block(pages) } finally { pages.values.forEach { it.release() } }
    }

    private inline fun <T> withFilter(page: Mat, f: PageFilter, block: (Mat) -> T): T {
        val out = applyFilter(page, f)
        try { return block(out) } finally { out.release() }
    }

    private fun bytes(m: Mat): ByteArray = ByteArray(m.total().toInt() * m.channels()).also { m.get(0, 0, it) }

    private fun lab(m: Mat): Mat = Mat().also { Imgproc.cvtColor(m, it, Imgproc.COLOR_BGR2Lab) }

    private fun meanL(m: Mat): Double { val l = lab(m); val v = Core.mean(l).`val`[0]; l.release(); return v }

    private fun meanChroma(m: Mat): Double {
        val l = lab(m)
        val a = Mat(); val b = Mat()
        Core.extractChannel(l, a, 1); Core.extractChannel(l, b, 2)
        val af = Mat(); val bf = Mat()
        a.convertTo(af, CvType.CV_32F, 1.0, -128.0); b.convertTo(bf, CvType.CV_32F, 1.0, -128.0)
        val c = Mat(); Core.magnitude(af, bf, c)
        val v = Core.mean(c).`val`[0]
        listOf(l, a, b, af, bf, c).forEach { it.release() }
        return v
    }

    private fun meanAbsChange(a: Mat, b: Mat): Double {
        val d = Mat(); Core.absdiff(a, b, d)
        val v = Core.mean(d).let { (it.`val`[0] + it.`val`[1] + it.`val`[2]) / 3 }
        d.release(); return v
    }

    private fun meanGrey(m: Mat, r: Rect): Double {
        val g = Mat(); Imgproc.cvtColor(m, g, Imgproc.COLOR_BGR2GRAY)
        val sub = g.submat(r); val v = Core.mean(sub).`val`[0]
        sub.release(); g.release(); return v
    }

    @Test
    fun everyFilterIsRepeatable() = withPages { pages ->
        for ((name, page) in pages) for (f in PageFilter.entries) {
            val a = applyFilter(page, f); val b = applyFilter(page, f)
            assertThat(bytes(a)).describedAs("$f on $name").isEqualTo(bytes(b))
            a.release(); b.release()
        }
    }

    @Test
    fun originalIsUnchanged() = withPages { pages ->
        for ((name, page) in pages) withFilter(page, PageFilter.ORIGINAL) {
            assertThat(it.nativeObjAddr).isNotEqualTo(page.nativeObjAddr)
            assertThat(bytes(it)).describedAs(name).isEqualTo(bytes(page))
        }
    }

    @Test
    fun noFilterChangesItsInput() = withPages { pages ->
        for ((name, page) in pages) {
            val before = bytes(page)
            for (f in PageFilter.entries) applyFilter(page, f).release()
            assertThat(bytes(page)).describedAs(name).isEqualTo(before)
        }
    }

    @Test
    fun ecoUsesLessInkThanEnhance() = withPages { pages ->
        for ((name, page) in pages) {
            val eco = withFilter(page, PageFilter.ECO) { estimatedInk(it) }
            val enh = withFilter(page, PageFilter.ENHANCE) { estimatedInk(it) }
            println("INK $name eco=$eco enhance=$enh")
            assertThat(eco).describedAs(name).isLessThan(enh)
        }
    }

    @Test
    fun ecoKeepsTextReadable() = withPages { pages ->
        for ((name, page) in pages) withFilter(page, PageFilter.ECO) { out ->
            val text = words.map { meanGrey(out, Rect(it.x + 1, it.y + 1, it.width - 2, it.height - 2)) }.average()
            val bg = meanGrey(out, emptyPaper)
            println("ECO $name text=$text background=$bg")
            assertThat(bg - text).describedAs(name).isGreaterThanOrEqualTo(60.0)
        }
    }

    @Test
    fun ecoBackgroundIsWhite() = withPages { pages ->
        for ((name, page) in pages) withFilter(page, PageFilter.ECO) { out ->
            val g = Mat(); Imgproc.cvtColor(out, g, Imgproc.COLOR_BGR2GRAY)
            val sub = g.submat(emptyPaper)
            val white = Core.countNonZero(Mat().also { Core.compare(sub, Scalar(255.0), it, Core.CMP_EQ) }) / sub.total().toDouble()
            println("ECO white $name $white")
            assertThat(white).describedAs(name).isGreaterThanOrEqualTo(0.95)
            sub.release(); g.release()
        }
    }

    private fun lSub(m: Mat, r: Rect): Mat { val l = lab(m); val c = Mat(); Core.extractChannel(l, c, 0); l.release(); val sub = c.submat(r).clone(); c.release(); return sub }

    /** Background-only areas on every generated page (paper, and the dark corner of the shadow page). */
    private val backgroundAreas = listOf(emptyPaper, shadowSpot)

    @Test
    fun lightenNeverDarkensPaper() = withPages { pages ->
        for ((name, page) in pages) withFilter(page, PageFilter.LIGHTEN) { out ->
            for (r in backgroundAreas) {
                val a = lSub(page, r); val b = lSub(out, r)
                val d = Mat(); Core.subtract(a, b, d) // saturates: only positive (darker) values remain
                val darker = Mat(); Core.compare(d, Scalar(8.0), darker, Core.CMP_GT)
                val share = Core.countNonZero(darker) / a.total().toDouble()
                println("DARKER $name $r $share")
                assertThat(share).describedAs(name).isLessThanOrEqualTo(0.01)
                listOf(a, b, d, darker).forEach { it.release() }
            }
        }
    }

    @Test
    fun lightenPaperIsWhite() = withPages { pages ->
        for ((name, page) in pages) withFilter(page, PageFilter.LIGHTEN) { out ->
            val g = Mat(); Imgproc.cvtColor(out, g, Imgproc.COLOR_BGR2GRAY)
            for (r in backgroundAreas) {
                val sub = g.submat(r)
                val bright = Mat(); Core.compare(sub, Scalar(249.5), bright, Core.CMP_GT)
                val share = Core.countNonZero(bright) / sub.total().toDouble()
                println("LIGHTEN white $name $r $share")
                assertThat(share).describedAs("$name $r").isGreaterThanOrEqualTo(0.95)
                sub.release(); bright.release()
            }
            g.release()
        }
    }

    private fun textMean(m: Mat) = words.map { meanGrey(m, Rect(it.x + 1, it.y + 1, it.width - 2, it.height - 2)) }.average()

    @Test
    fun lightenTextIsDarkLikeBw() = withPages { pages ->
        for ((name, page) in pages) {
            val bw = withFilter(page, PageFilter.BW) { textMean(it) }
            val lighten = withFilter(page, PageFilter.LIGHTEN) { textMean(it) }
            println("LIGHTEN text $name lighten=$lighten bw=$bw")
            assertThat(lighten).describedAs(name).isLessThanOrEqualTo(bw + 30.0)
        }
    }

    /** Mean (a, b) offset from neutral over [r]: its length is the chroma and its angle the hue. */
    private fun meanAb(m: Mat, r: Rect): DoubleArray {
        val l = lab(m); val sub = l.submat(r); val v = Core.mean(sub).`val`
        sub.release(); l.release(); return doubleArrayOf(v[1] - 128.0, v[2] - 128.0)
    }

    @Test
    fun lightenKeepsColour() = withPages { pages ->
        for ((name, page) in pages) withFilter(page, PageFilter.LIGHTEN) { out ->
            for ((what, r) in listOf("colour block" to colourRect, "photo" to photoRect)) {
                val (a0, b0) = meanAb(page, r); val (a1, b1) = meanAb(out, r)
                val chroma = Math.hypot(a1, b1) / Math.hypot(a0, b0)
                var hue = Math.toDegrees(Math.atan2(b1, a1) - Math.atan2(b0, a0))
                hue = Math.abs((hue + 540.0) % 360.0 - 180.0)
                println("LIGHTEN colour $name $what chroma x$chroma hue shift $hue")
                assertThat(chroma).describedAs("$name $what chroma").isGreaterThanOrEqualTo(0.7)
                assertThat(hue).describedAs("$name $what hue").isLessThanOrEqualTo(15.0)
            }
        }
    }

    /** Share of pixels in [r] whose L differs from the pixel to the right, or the one below, by more than 60 (a hard edge). */
    private fun hardEdgeShare(m: Mat, r: Rect): Double {
        val l = lSub(m, Rect(r.x, r.y, r.width + 1, r.height + 1)); val f = Mat(); l.convertTo(f, CvType.CV_32F)
        var hard = 0
        for (y in 0 until r.height) for (x in 0 until r.width) {
            val v = f.get(y, x)[0]
            if (Math.abs(v - f.get(y, x + 1)[0]) > 60 || Math.abs(v - f.get(y + 1, x)[0]) > 60) hard++
        }
        l.release(); f.release()
        return hard / (r.width * r.height).toDouble()
    }

    @Test
    fun lightenKeepsPhotosSmooth() = withPages { pages ->
        for ((name, page) in pages) withFilter(page, PageFilter.LIGHTEN) { out ->
            val before = hardEdgeShare(page, photoRect); val after = hardEdgeShare(out, photoRect)
            println("LIGHTEN photo edges $name in=$before out=$after")
            assertThat(after).describedAs(name).isLessThanOrEqualTo(2 * before + 0.01)
        }
    }

    @Test
    fun lightenLiftsShadow() = withPages { pages ->
        val page = pages.getValue("shadow")
        withFilter(page, PageFilter.LIGHTEN) { out ->
            val a = lSub(page, shadowSpot); val b = lSub(out, shadowSpot)
            val gain = Core.mean(b).`val`[0] - Core.mean(a).`val`[0]
            println("SHADOW L ${Core.mean(a).`val`[0]} -> ${Core.mean(b).`val`[0]}")
            assertThat(gain).isGreaterThanOrEqualTo(15.0)
            a.release(); b.release()
        }
    }

    @Test
    fun lightenBrightensPaper() = withPages { pages ->
        for (name in listOf("plain", "dark")) {
            val page = pages.getValue(name)
            withFilter(page, PageFilter.LIGHTEN) { out ->
                val med = { m: Mat -> val s = lSub(m, emptyPaper); val f = Mat(); s.reshape(1, 1).copyTo(f); val so = Mat(); Core.sort(f, so, Core.SORT_ASCENDING)
                    val v = so.get(0, so.cols() / 2)[0]; listOf(s, f, so).forEach { it.release() }; v }
                val before = med(page); val after = med(out)
                println("PAPER $name L $before -> $after")
                assertThat(after).describedAs(name).isGreaterThan(before)
                assertThat(after).describedAs(name).isGreaterThanOrEqualTo(225.0)
            }
        }
    }

    @Test
    fun bwIsOnlyBlackAndWhite() = withPages { pages ->
        for ((name, page) in pages) withFilter(page, PageFilter.BW) {
            val nonBinary = Mat()
            val ch = ArrayList<Mat>(); Core.split(it, ch)
            for (c in ch) {
                val notBlack = Mat(); val notWhite = Mat(); val both = Mat()
                Core.compare(c, Scalar(0.0), notBlack, Core.CMP_NE); Core.compare(c, Scalar(255.0), notWhite, Core.CMP_NE)
                Core.bitwise_and(notBlack, notWhite, both)
                assertThat(Core.countNonZero(both)).describedAs(name).isZero()
                listOf(notBlack, notWhite, both, c).forEach { m -> m.release() }
            }
            nonBinary.release()
        }
    }

    @Test
    fun greyscaleHasNoColour() = withPages { pages ->
        for ((name, page) in pages) withFilter(page, PageFilter.GREYSCALE) {
            val ch = ArrayList<Mat>(); Core.split(it, ch)
            for (i in 1..2) {
                val d = Mat(); Core.absdiff(ch[0], ch[i], d)
                assertThat(Core.minMaxLoc(d).maxVal).describedAs(name).isLessThanOrEqualTo(1.0)
                d.release()
            }
            ch.forEach { m -> m.release() }
        }
    }

    @Test
    fun filtersKeepSize() = withPages { pages ->
        for ((name, page) in pages) for (f in PageFilter.entries) withFilter(page, f) {
            assertThat(it.size()).describedAs("$f $name").isEqualTo(page.size())
            assertThat(it.type()).describedAs("$f $name").isEqualTo(CvType.CV_8UC3)
        }
    }


    // A small outline in a small preview gives a page of a few pixels (1.2.0 phone crash: a filter window of size 0).
    @Test
    fun everyFilterSurvivesTinyPages() {
        val failures = mutableListOf<String>()
        for ((w, h) in listOf(1 to 1, 3 to 2, 8 to 8, 30 to 45, 49 to 20, 1 to 300)) {
            val page = Mat(h, w, CvType.CV_8UC3, Scalar(200.0, 190.0, 180.0))
            for (filter in PageFilter.entries) {
                val out = try { applyFilter(page, filter) } catch (e: Exception) { failures += "$filter ${w}x$h: ${e.message?.substringAfter("error: ")?.take(110)}"; continue }
                if (out.cols() != w || out.rows() != h) failures += "$filter ${w}x$h: size ${out.cols()}x${out.rows()}"
                out.release()
            }
            page.release()
        }
        assertThat(failures).isEmpty()
    }
}
