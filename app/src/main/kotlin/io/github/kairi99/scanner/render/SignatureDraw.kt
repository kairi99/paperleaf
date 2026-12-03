// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.render

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import io.github.kairi99.scanner.signature.SignatureGeometry
import io.github.kairi99.scanner.signature.StoredSignature
import io.github.kairi99.scanner.signature.signatureGeometry
import io.github.kairi99.scanner.signature.smoothingStep
import io.github.kairi99.scanner.storage.PlacedSignature

/** Draws one signature's strokes, anti-aliased, with the pad's quadratic smoothing (each point is a control point, lines end at the midpoints). */
fun drawSignatureGeometry(canvas: Canvas, g: SignatureGeometry) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = g.argb; strokeWidth = g.widthPx; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    for (s in g.strokes) {
        val p = s.points
        val n = p.size / 2
        if (n == 0) continue
        if (n == 1) { paint.style = Paint.Style.FILL; canvas.drawCircle(p[0], p[1], g.widthPx / 2, paint); continue }
        paint.style = Paint.Style.STROKE
        val path = Path().apply {
            moveTo(p[0], p[1])
            for (i in 1 until n) { val q = smoothingStep(p, i); quadTo(q[0], q[1], q[2], q[3]) }
            lineTo(p[2 * n - 2], p[2 * n - 1])
        }
        canvas.drawPath(path, paint)
    }
}

/** Draws every placed signature on a [w] x [h] canvas (the finished, filtered page). */
fun drawSignatures(canvas: Canvas, w: Int, h: Int, items: List<Pair<PlacedSignature, StoredSignature>>) {
    for ((placed, s) in items) drawSignatureGeometry(canvas, signatureGeometry(placed.box, s, w, h))
}
