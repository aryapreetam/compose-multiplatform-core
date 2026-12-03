/*
 * Copyright 2026 Project Luta
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package androidx.compose.ui.graphics

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

actual fun Path(): Path = DomPath()

sealed interface DomPathOp {
    data class MoveTo(val x: Float, val y: Float) : DomPathOp
    data class LineTo(val x: Float, val y: Float) : DomPathOp
    data class QuadTo(val x1: Float, val y1: Float, val x2: Float, val y2: Float) : DomPathOp
    data class CubicTo(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val x3: Float, val y3: Float) : DomPathOp
    data class ArcTo(
        val rx: Float,
        val ry: Float,
        val largeArc: Int,
        val sweep: Int,
        val x: Float,
        val y: Float
    ) : DomPathOp
    object Close : DomPathOp
}

class DomPath : Path {
    override var fillType: PathFillType = PathFillType.NonZero

    val operations = mutableListOf<DomPathOp>()
    internal val intersectClips = mutableListOf<DomPath>()
    internal val differenceMasks = mutableListOf<DomPath>()
    private val svgCommands = StringBuilder()
    private var currentX = 0f
    private var currentY = 0f
    private var minX = Float.POSITIVE_INFINITY
    private var minY = Float.POSITIVE_INFINITY
    private var maxX = Float.NEGATIVE_INFINITY
    private var maxY = Float.NEGATIVE_INFINITY
    private var hasPoints = false

    fun toSvgPathData(): String = svgCommands.toString()

    override val isConvex: Boolean get() = true
    override val isEmpty: Boolean get() = !hasPoints

    private fun updateBounds(x: Float, y: Float) {
        hasPoints = true
        minX = min(minX, x)
        minY = min(minY, y)
        maxX = max(maxX, x)
        maxY = max(maxY, y)
    }

    override fun moveTo(x: Float, y: Float) {
        operations.add(DomPathOp.MoveTo(x, y))
        svgCommands.append("M $x $y ")
        currentX = x
        currentY = y
        updateBounds(x, y)
    }

    override fun relativeMoveTo(dx: Float, dy: Float) {
        moveTo(currentX + dx, currentY + dy)
    }

    override fun lineTo(x: Float, y: Float) {
        operations.add(DomPathOp.LineTo(x, y))
        svgCommands.append("L $x $y ")
        currentX = x
        currentY = y
        updateBounds(x, y)
    }

    override fun relativeLineTo(dx: Float, dy: Float) {
        lineTo(currentX + dx, currentY + dy)
    }

    @Deprecated("Use quadraticTo()", ReplaceWith("quadraticTo(x1, y1, x2, y2)"))
    override fun quadraticBezierTo(x1: Float, y1: Float, x2: Float, y2: Float) {
        quadraticTo(x1, y1, x2, y2)
    }

    override fun quadraticTo(x1: Float, y1: Float, x2: Float, y2: Float) {
        operations.add(DomPathOp.QuadTo(x1, y1, x2, y2))
        svgCommands.append("Q $x1 $y1, $x2 $y2 ")
        currentX = x2
        currentY = y2
        updateBounds(x1, y1)
        updateBounds(x2, y2)
    }

    @Deprecated("Use relativeQuadraticTo()", ReplaceWith("relativeQuadraticTo(dx1, dy1, dx2, dy2)"))
    override fun relativeQuadraticBezierTo(dx1: Float, dy1: Float, dx2: Float, dy2: Float) {
        relativeQuadraticTo(dx1, dy1, dx2, dy2)
    }

    override fun relativeQuadraticTo(dx1: Float, dy1: Float, dx2: Float, dy2: Float) {
        quadraticTo(currentX + dx1, currentY + dy1, currentX + dx2, currentY + dy2)
    }

    override fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        operations.add(DomPathOp.CubicTo(x1, y1, x2, y2, x3, y3))
        svgCommands.append("C $x1 $y1, $x2 $y2, $x3 $y3 ")
        currentX = x3
        currentY = y3
        updateBounds(x1, y1)
        updateBounds(x2, y2)
        updateBounds(x3, y3)
    }

    override fun relativeCubicTo(dx1: Float, dy1: Float, dx2: Float, dy2: Float, dx3: Float, dy3: Float) {
        cubicTo(currentX + dx1, currentY + dy1, currentX + dx2, currentY + dy2, currentX + dx3, currentY + dy3)
    }

    override fun arcTo(rect: Rect, startAngleDegrees: Float, sweepAngleDegrees: Float, forceMoveTo: Boolean) {
        val rx = rect.width / 2f
        val ry = rect.height / 2f
        if (rx <= 0f || ry <= 0f || sweepAngleDegrees == 0f) return
        val cx = rect.left + rx
        val cy = rect.top + ry

        val startRad = startAngleDegrees * PI / 180.0
        val x1 = cx + (rx * cos(startRad)).toFloat()
        val y1 = cy + (ry * sin(startRad)).toFloat()

        if (forceMoveTo || !hasPoints) {
            moveTo(x1, y1)
        } else {
            lineTo(x1, y1)
        }

        val sweepFlag = if (sweepAngleDegrees > 0f) 1 else 0
        if (abs(sweepAngleDegrees) >= 360f) {
            val midRad = (startAngleDegrees + if (sweepAngleDegrees > 0f) 180f else -180f) * PI / 180.0
            val mx = cx + (rx * cos(midRad)).toFloat()
            val my = cy + (ry * sin(midRad)).toFloat()
            operations.add(DomPathOp.ArcTo(rx, ry, 0, sweepFlag, mx, my))
            svgCommands.append("A $rx $ry 0 0 $sweepFlag $mx $my ")
            operations.add(DomPathOp.ArcTo(rx, ry, 0, sweepFlag, x1, y1))
            svgCommands.append("A $rx $ry 0 0 $sweepFlag $x1 $y1 ")
            currentX = x1
            currentY = y1
            updateBounds(rect.left, rect.top)
            updateBounds(rect.right, rect.bottom)
        } else {
            val endRad = (startAngleDegrees + sweepAngleDegrees) * PI / 180.0
            val x2 = cx + (rx * cos(endRad)).toFloat()
            val y2 = cy + (ry * sin(endRad)).toFloat()
            val largeArc = if (abs(sweepAngleDegrees) > 180f) 1 else 0
            operations.add(DomPathOp.ArcTo(rx, ry, largeArc, sweepFlag, x2, y2))
            svgCommands.append("A $rx $ry 0 $largeArc $sweepFlag $x2 $y2 ")
            currentX = x2
            currentY = y2
            updateBounds(x1, y1)
            updateBounds(x2, y2)
        }
    }

    @Deprecated("addRect with direction", level = DeprecationLevel.HIDDEN)
    override fun addRect(rect: Rect) {
        addRect(rect, Path.Direction.CounterClockwise)
    }

    override fun addRect(rect: Rect, direction: Path.Direction) {
        moveTo(rect.left, rect.top)
        lineTo(rect.right, rect.top)
        lineTo(rect.right, rect.bottom)
        lineTo(rect.left, rect.bottom)
        close()
    }

    @Deprecated("addOval with direction", level = DeprecationLevel.HIDDEN)
    override fun addOval(oval: Rect) {
        addOval(oval, Path.Direction.CounterClockwise)
    }

    override fun addOval(oval: Rect, direction: Path.Direction) {
        arcTo(oval, 0f, 360f, true)
        close()
    }

    @Deprecated("addRoundRect with direction", level = DeprecationLevel.HIDDEN)
    override fun addRoundRect(roundRect: RoundRect) {
        addRoundRect(roundRect, Path.Direction.CounterClockwise)
    }

    override fun addRoundRect(roundRect: RoundRect, direction: Path.Direction) {
        val rx = roundRect.topLeftCornerRadius.x
        moveTo(roundRect.left + rx, roundRect.top)
        lineTo(roundRect.right - roundRect.topRightCornerRadius.x, roundRect.top)
        quadraticTo(roundRect.right, roundRect.top, roundRect.right, roundRect.top + roundRect.topRightCornerRadius.y)
        lineTo(roundRect.right, roundRect.bottom - roundRect.bottomRightCornerRadius.y)
        quadraticTo(roundRect.right, roundRect.bottom, roundRect.right - roundRect.bottomRightCornerRadius.x, roundRect.bottom)
        lineTo(roundRect.left + roundRect.bottomLeftCornerRadius.x, roundRect.bottom)
        quadraticTo(roundRect.left, roundRect.bottom, roundRect.left, roundRect.bottom - roundRect.bottomLeftCornerRadius.y)
        lineTo(roundRect.left, roundRect.top + roundRect.topLeftCornerRadius.y)
        quadraticTo(roundRect.left, roundRect.top, roundRect.left + rx, roundRect.top)
        close()
    }

    override fun addArc(oval: Rect, startAngleDegrees: Float, sweepAngleDegrees: Float) {
        arcTo(oval, startAngleDegrees, sweepAngleDegrees, true)
    }

    override fun addArcRad(oval: Rect, startAngleRadians: Float, sweepAngleRadians: Float) {
        arcToRad(oval, startAngleRadians, sweepAngleRadians, true)
    }

    override fun addPath(path: Path, offset: Offset) {
        if (path is DomPath) {
            val ox = offset.x
            val oy = offset.y
            for (op in path.operations) {
                when (op) {
                    is DomPathOp.MoveTo -> moveTo(op.x + ox, op.y + oy)
                    is DomPathOp.LineTo -> lineTo(op.x + ox, op.y + oy)
                    is DomPathOp.QuadTo -> quadraticTo(op.x1 + ox, op.y1 + oy, op.x2 + ox, op.y2 + oy)
                    is DomPathOp.CubicTo -> cubicTo(op.x1 + ox, op.y1 + oy, op.x2 + ox, op.y2 + oy, op.x3 + ox, op.y3 + oy)
                    is DomPathOp.ArcTo -> {
                        val nx = op.x + ox
                        val ny = op.y + oy
                        operations.add(op.copy(x = nx, y = ny))
                        svgCommands.append("A ${op.rx} ${op.ry} 0 ${op.largeArc} ${op.sweep} $nx $ny ")
                        currentX = nx
                        currentY = ny
                        updateBounds(nx, ny)
                    }
                    is DomPathOp.Close -> close()
                }
            }
        }
    }

    override fun close() {
        operations.add(DomPathOp.Close)
        svgCommands.append("Z ")
    }

    override fun reset() {
        operations.clear()
        intersectClips.clear()
        differenceMasks.clear()
        svgCommands.clear()
        currentX = 0f
        currentY = 0f
        minX = Float.POSITIVE_INFINITY
        minY = Float.POSITIVE_INFINITY
        maxX = Float.NEGATIVE_INFINITY
        maxY = Float.NEGATIVE_INFINITY
        hasPoints = false
    }

    override fun rewind() {
        reset()
    }

    private fun rebuildFromOps(newOps: List<DomPathOp>) {
        reset()
        for (op in newOps) {
            when (op) {
                is DomPathOp.MoveTo -> moveTo(op.x, op.y)
                is DomPathOp.LineTo -> lineTo(op.x, op.y)
                is DomPathOp.QuadTo -> quadraticTo(op.x1, op.y1, op.x2, op.y2)
                is DomPathOp.CubicTo -> cubicTo(op.x1, op.y1, op.x2, op.y2, op.x3, op.y3)
                is DomPathOp.ArcTo -> {
                    operations.add(op)
                    svgCommands.append("A ${op.rx} ${op.ry} 0 ${op.largeArc} ${op.sweep} ${op.x} ${op.y} ")
                    currentX = op.x
                    currentY = op.y
                    updateBounds(op.x, op.y)
                }
                is DomPathOp.Close -> close()
            }
        }
    }

    private fun copyPath(): DomPath {
        val copy = DomPath()
        copy.fillType = this.fillType
        copy.addPath(this)
        for (c in intersectClips) copy.intersectClips.add(c.copyPath())
        for (m in differenceMasks) copy.differenceMasks.add(m.copyPath())
        return copy
    }

    override fun translate(offset: Offset) {
        if (offset == Offset.Zero) return
        val ox = offset.x
        val oy = offset.y
        val savedClips = intersectClips.map { it.copyPath().apply { translate(offset) } }
        val savedMasks = differenceMasks.map { it.copyPath().apply { translate(offset) } }
        val shifted = operations.map { op ->
            when (op) {
                is DomPathOp.MoveTo -> DomPathOp.MoveTo(op.x + ox, op.y + oy)
                is DomPathOp.LineTo -> DomPathOp.LineTo(op.x + ox, op.y + oy)
                is DomPathOp.QuadTo -> DomPathOp.QuadTo(op.x1 + ox, op.y1 + oy, op.x2 + ox, op.y2 + oy)
                is DomPathOp.CubicTo -> DomPathOp.CubicTo(op.x1 + ox, op.y1 + oy, op.x2 + ox, op.y2 + oy, op.x3 + ox, op.y3 + oy)
                is DomPathOp.ArcTo -> op.copy(x = op.x + ox, y = op.y + oy)
                is DomPathOp.Close -> DomPathOp.Close
            }
        }
        rebuildFromOps(shifted)
        intersectClips.addAll(savedClips)
        differenceMasks.addAll(savedMasks)
    }

    override fun transform(matrix: Matrix) {
        val savedClips = intersectClips.map { it.copyPath().apply { transform(matrix) } }
        val savedMasks = differenceMasks.map { it.copyPath().apply { transform(matrix) } }
        val sx = kotlin.math.hypot(matrix.values[0], matrix.values[1])
        val sy = kotlin.math.hypot(matrix.values[4], matrix.values[5])
        val mapped = operations.map { op ->
            when (op) {
                is DomPathOp.MoveTo -> {
                    val p = matrix.map(Offset(op.x, op.y))
                    DomPathOp.MoveTo(p.x, p.y)
                }
                is DomPathOp.LineTo -> {
                    val p = matrix.map(Offset(op.x, op.y))
                    DomPathOp.LineTo(p.x, p.y)
                }
                is DomPathOp.QuadTo -> {
                    val p1 = matrix.map(Offset(op.x1, op.y1))
                    val p2 = matrix.map(Offset(op.x2, op.y2))
                    DomPathOp.QuadTo(p1.x, p1.y, p2.x, p2.y)
                }
                is DomPathOp.CubicTo -> {
                    val p1 = matrix.map(Offset(op.x1, op.y1))
                    val p2 = matrix.map(Offset(op.x2, op.y2))
                    val p3 = matrix.map(Offset(op.x3, op.y3))
                    DomPathOp.CubicTo(p1.x, p1.y, p2.x, p2.y, p3.x, p3.y)
                }
                is DomPathOp.ArcTo -> {
                    val p = matrix.map(Offset(op.x, op.y))
                    op.copy(rx = op.rx * sx, ry = op.ry * sy, x = p.x, y = p.y)
                }
                is DomPathOp.Close -> DomPathOp.Close
            }
        }
        rebuildFromOps(mapped)
        intersectClips.addAll(savedClips)
        differenceMasks.addAll(savedMasks)
    }

    override fun getBounds(): Rect {
        return if (hasPoints) {
            Rect(minX, minY, maxX, maxY)
        } else {
            Rect.Zero
        }
    }

    override fun op(path1: Path, path2: Path, operation: PathOperation): Boolean {
        val p1 = (path1 as? DomPath)?.copyPath()
        val p2 = (path2 as? DomPath)?.copyPath()
        reset()
        if (p1 == null && p2 == null) return false
        when (operation) {
            PathOperation.Intersect -> {
                if (p1 == null || p2 == null) return false
                addPath(p1)
                intersectClips.addAll(p1.intersectClips)
                differenceMasks.addAll(p1.differenceMasks)
                intersectClips.add(p2)
                intersectClips.addAll(p2.intersectClips)
                differenceMasks.addAll(p2.differenceMasks)
                val b1 = p1.getBounds()
                val b2 = p2.getBounds()
                val il = maxOf(b1.left, b2.left)
                val it = maxOf(b1.top, b2.top)
                val ir = minOf(b1.right, b2.right)
                val ib = minOf(b1.bottom, b2.bottom)
                if (ir >= il && ib >= it) {
                    minX = il
                    minY = it
                    maxX = ir
                    maxY = ib
                    hasPoints = true
                }
            }
            PathOperation.Difference -> {
                if (p1 == null) return false
                addPath(p1)
                intersectClips.addAll(p1.intersectClips)
                differenceMasks.addAll(p1.differenceMasks)
                if (p2 != null) differenceMasks.add(p2)
            }
            PathOperation.ReverseDifference -> {
                if (p2 == null) return false
                addPath(p2)
                intersectClips.addAll(p2.intersectClips)
                differenceMasks.addAll(p2.differenceMasks)
                if (p1 != null) differenceMasks.add(p1)
            }
            PathOperation.Xor -> {
                if (p1 != null) addPath(p1)
                if (p2 != null) addPath(p2)
                fillType = PathFillType.EvenOdd
            }
            else -> {
                // PathOperation.Union
                if (p1 != null) addPath(p1)
                if (p2 != null) addPath(p2)
            }
        }
        return true
    }
}
