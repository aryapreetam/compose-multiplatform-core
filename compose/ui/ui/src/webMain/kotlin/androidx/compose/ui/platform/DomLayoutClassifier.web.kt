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

package androidx.compose.ui.platform

import kotlin.math.abs

internal enum class DomLayoutMode {
    ABSOLUTE,
    FLEX_ROW,
    FLEX_COLUMN,
    GRID_OVERLAY,
}

internal data class ChildBox(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val hasLayerTransform: Boolean,
)

internal data class ChildFlowStyle(
    val useFlowPosition: Boolean = false,
    val marginLeftPx: Int = 0,
    val marginTopPx: Int = 0,
    val alignSelf: String = "",
    val justifySelf: String = "",
    val gridArea: String = "",
)

internal data class ContainerLayoutPlan(
    val mode: DomLayoutMode,
    val flexDirection: String = "",
    val justifyContent: String = "",
    val alignItems: String = "",
    val gapPx: Int = 0,
    val padTopPx: Int = 0,
    val padRightPx: Int = 0,
    val padBottomPx: Int = 0,
    val padLeftPx: Int = 0,
    val placeItemsCss: String = "",
    val childStyles: List<ChildFlowStyle> = emptyList(),
)

/**
 * Pure geometric layout classifier mapping placed Compose child bounding boxes inside a container
 * to native CSS Flexbox (`FLEX_ROW`, `FLEX_COLUMN`) or CSS Grid (`GRID_OVERLAY`), falling back
 * to `ABSOLUTE` placement when coordinates cannot be expressed within `0.1px` without transforms.
 *
 * Operates exclusively on numeric bounds (`LayoutNode` dimensions and border insets) with zero
 * knowledge of composable or `MeasurePolicy` names.
 */
internal object DomLayoutClassifier {

    private const val TOLERANCE_PX = 0.1
    private const val SPACE_BETWEEN_MIN_GAP_PX = 48

    fun classify(
        containerWidth: Int,
        containerHeight: Int,
        borderWidthPx: Float,
        children: List<ChildBox>,
        eligibleForFlow: Boolean,
    ): ContainerLayoutPlan {
        if (!eligibleForFlow || children.isEmpty() || containerWidth <= 0 || containerHeight <= 0) {
            return absolutePlan(children.size)
        }
        val b = borderWidthPx.toInt()
        if (abs(borderWidthPx - b.toFloat()) > 0.001f || b < 0) {
            return absolutePlan(children.size)
        }
        val innerW = containerWidth - 2 * b
        val innerH = containerHeight - 2 * b
        if (innerW < 0 || innerH < 0) {
            return absolutePlan(children.size)
        }
        val rightEdge = containerWidth - b
        val bottomEdge = containerHeight - b
        for (i in children.indices) {
            val c = children[i]
            if (
                c.hasLayerTransform ||
                c.width < 0 ||
                c.height < 0 ||
                c.x < b ||
                c.y < b ||
                c.x + c.width > rightEdge ||
                c.y + c.height > bottomEdge
            ) {
                return absolutePlan(children.size)
            }
        }

        if (children.size >= 2) {
            var isHorizontal = true
            for (i in 0 until children.size - 1) {
                if (children[i].x + children[i].width > children[i + 1].x) {
                    isHorizontal = false
                    break
                }
            }
            if (isHorizontal) {
                return classifyFlexRow(b, innerW, innerH, rightEdge, bottomEdge, children)
            }

            var isVertical = true
            for (i in 0 until children.size - 1) {
                if (children[i].y + children[i].height > children[i + 1].y) {
                    isVertical = false
                    break
                }
            }
            if (isVertical) {
                return classifyFlexColumn(b, innerW, innerH, rightEdge, bottomEdge, children)
            }
        }

        return classifyGridOverlay(b, innerW, innerH, rightEdge, bottomEdge, children)
    }

    private fun absolutePlan(childCount: Int): ContainerLayoutPlan =
        ContainerLayoutPlan(
            mode = DomLayoutMode.ABSOLUTE,
            childStyles = List(childCount) { ChildFlowStyle(useFlowPosition = false) },
        )

    private fun classifyFlexRow(
        b: Int,
        innerW: Int,
        innerH: Int,
        rightEdge: Int,
        bottomEdge: Int,
        children: List<ChildBox>,
    ): ContainerLayoutPlan {
        val n = children.size
        val first = children.first()
        val last = children.last()
        var padLeft = first.x - b
        var padRight = rightEdge - (last.x + last.width)
        val gaps = IntArray(n - 1) { i -> children[i + 1].x - (children[i].x + children[i].width) }
        val totalChildrenW = children.sumOf { it.width }
        val uniformGaps = gaps.all { it == gaps[0] }

        val marginLefts = IntArray(n)
        var justifyContent = "flex-start"
        var gapPx = 0

        val contentFreeW = (innerW - padLeft - padRight) - totalChildrenW
        val looksLikeSpaceBetween = padLeft == padRight &&
            gaps.all { it > 0 } &&
            ((n >= 3 && !uniformGaps) || gaps[0] >= SPACE_BETWEEN_MIN_GAP_PX) &&
            matchesSpaceBetween(
                startEdge = b + padLeft,
                freeSpace = contentFreeW,
                sizes = IntArray(n) { children[it].width },
                positions = IntArray(n) { children[it].x },
            )

        if (looksLikeSpaceBetween) {
            justifyContent = "space-between"
            gapPx = 0
        } else if (uniformGaps) {
            val g = gaps[0]
            gapPx = g
            val totalUsed = totalChildrenW + g * (n - 1)
            val freeSpace = innerW - totalUsed
            when {
                padLeft == 0 -> {
                    justifyContent = "flex-start"
                    padLeft = 0
                    padRight = 0
                }
                padRight == 0 -> {
                    justifyContent = "flex-end"
                    padLeft = 0
                    padRight = 0
                }
                abs(padLeft - freeSpace / 2.0) <= TOLERANCE_PX -> {
                    justifyContent = "center"
                    padLeft = 0
                    padRight = 0
                }
                else -> {
                    justifyContent = "flex-start"
                }
            }
        } else {
            justifyContent = "flex-start"
            gapPx = 0
            for (i in 1 until n) {
                marginLefts[i] = gaps[i - 1]
            }
        }

        val marginTops = IntArray(n)
        val alignItems: String
        val padTop: Int
        val padBottom: Int

        val minTop = children.minOf { it.y - b }
        val minBottom = children.minOf { bottomEdge - (it.y + it.height) }
        val crossContentH = innerH - minTop - minBottom

        when {
            children.all { it.y == b } -> {
                alignItems = "flex-start"
                padTop = 0
                padBottom = 0
            }
            children.all { it.y + it.height == bottomEdge } -> {
                alignItems = "flex-end"
                padTop = 0
                padBottom = 0
            }
            minTop == minBottom &&
                children.all { abs((it.y - b - minTop) - (crossContentH - it.height) / 2.0) <= TOLERANCE_PX } -> {
                alignItems = "center"
                padTop = minTop
                padBottom = minBottom
            }
            else -> {
                alignItems = "flex-start"
                padTop = minTop
                padBottom = minBottom
                for (i in 0 until n) {
                    marginTops[i] = (children[i].y - b) - minTop
                }
            }
        }

        return ContainerLayoutPlan(
            mode = DomLayoutMode.FLEX_ROW,
            flexDirection = "row",
            justifyContent = justifyContent,
            alignItems = alignItems,
            gapPx = gapPx,
            padTopPx = padTop,
            padRightPx = padRight,
            padBottomPx = padBottom,
            padLeftPx = padLeft,
            childStyles = List(n) { i ->
                ChildFlowStyle(
                    useFlowPosition = true,
                    marginLeftPx = marginLefts[i],
                    marginTopPx = marginTops[i],
                )
            },
        )
    }

    private fun classifyFlexColumn(
        b: Int,
        innerW: Int,
        innerH: Int,
        rightEdge: Int,
        bottomEdge: Int,
        children: List<ChildBox>,
    ): ContainerLayoutPlan {
        val n = children.size
        val first = children.first()
        val last = children.last()
        var padTop = first.y - b
        var padBottom = bottomEdge - (last.y + last.height)
        val gaps = IntArray(n - 1) { i -> children[i + 1].y - (children[i].y + children[i].height) }
        val totalChildrenH = children.sumOf { it.height }
        val uniformGaps = gaps.all { it == gaps[0] }

        val marginTops = IntArray(n)
        var justifyContent = "flex-start"
        var gapPx = 0

        val contentFreeH = (innerH - padTop - padBottom) - totalChildrenH
        val looksLikeSpaceBetween = padTop == padBottom &&
            gaps.all { it > 0 } &&
            ((n >= 3 && !uniformGaps) || gaps[0] >= SPACE_BETWEEN_MIN_GAP_PX) &&
            matchesSpaceBetween(
                startEdge = b + padTop,
                freeSpace = contentFreeH,
                sizes = IntArray(n) { children[it].height },
                positions = IntArray(n) { children[it].y },
            )

        if (looksLikeSpaceBetween) {
            justifyContent = "space-between"
            gapPx = 0
        } else if (uniformGaps) {
            val g = gaps[0]
            gapPx = g
            val totalUsed = totalChildrenH + g * (n - 1)
            val freeSpace = innerH - totalUsed
            when {
                padTop == 0 -> {
                    justifyContent = "flex-start"
                    padTop = 0
                    padBottom = 0
                }
                padBottom == 0 -> {
                    justifyContent = "flex-end"
                    padTop = 0
                    padBottom = 0
                }
                abs(padTop - freeSpace / 2.0) <= TOLERANCE_PX -> {
                    justifyContent = "center"
                    padTop = 0
                    padBottom = 0
                }
                else -> {
                    justifyContent = "flex-start"
                }
            }
        } else {
            justifyContent = "flex-start"
            gapPx = 0
            for (i in 1 until n) {
                marginTops[i] = gaps[i - 1]
            }
        }

        val marginLefts = IntArray(n)
        val alignItems: String
        val padLeft: Int
        val padRight: Int

        val minLeft = children.minOf { it.x - b }
        val minRight = children.minOf { rightEdge - (it.x + it.width) }
        val crossContentW = innerW - minLeft - minRight

        when {
            children.all { it.x == b } -> {
                alignItems = "flex-start"
                padLeft = 0
                padRight = 0
            }
            children.all { it.x + it.width == rightEdge } -> {
                alignItems = "flex-end"
                padLeft = 0
                padRight = 0
            }
            minLeft == minRight &&
                children.all { abs((it.x - b - minLeft) - (crossContentW - it.width) / 2.0) <= TOLERANCE_PX } -> {
                alignItems = "center"
                padLeft = minLeft
                padRight = minRight
            }
            else -> {
                alignItems = "flex-start"
                padLeft = minLeft
                padRight = minRight
                for (i in 0 until n) {
                    marginLefts[i] = (children[i].x - b) - minLeft
                }
            }
        }

        return ContainerLayoutPlan(
            mode = DomLayoutMode.FLEX_COLUMN,
            flexDirection = "column",
            justifyContent = justifyContent,
            alignItems = alignItems,
            gapPx = gapPx,
            padTopPx = padTop,
            padRightPx = padRight,
            padBottomPx = padBottom,
            padLeftPx = padLeft,
            childStyles = List(n) { i ->
                ChildFlowStyle(
                    useFlowPosition = true,
                    marginLeftPx = marginLefts[i],
                    marginTopPx = marginTops[i],
                )
            },
        )
    }

    private fun classifyGridOverlay(
        b: Int,
        innerW: Int,
        innerH: Int,
        rightEdge: Int,
        bottomEdge: Int,
        children: List<ChildBox>,
    ): ContainerLayoutPlan {
        val rawStyles = children.map { c ->
            var marginLeft = 0
            val justifySelf = when {
                c.x == b -> "start"
                c.x + c.width == rightEdge -> "end"
                abs((c.x - b) - (innerW - c.width) / 2.0) <= TOLERANCE_PX -> "center"
                else -> {
                    marginLeft = c.x - b
                    "start"
                }
            }

            var marginTop = 0
            val alignSelf = when {
                c.y == b -> "start"
                c.y + c.height == bottomEdge -> "end"
                abs((c.y - b) - (innerH - c.height) / 2.0) <= TOLERANCE_PX -> "center"
                else -> {
                    marginTop = c.y - b
                    "start"
                }
            }

            ChildFlowStyle(
                useFlowPosition = true,
                marginLeftPx = marginLeft,
                marginTopPx = marginTop,
                alignSelf = alignSelf,
                justifySelf = justifySelf,
                gridArea = "1 / 1",
            )
        }

        val first = rawStyles.first()
        val canPromotePlaceItems = rawStyles.all {
            it.marginLeftPx == 0 &&
                it.marginTopPx == 0 &&
                it.alignSelf == first.alignSelf &&
                it.justifySelf == first.justifySelf
        }

        return if (canPromotePlaceItems) {
            val placeItems = if (first.alignSelf == "center" && first.justifySelf == "center") {
                "center"
            } else {
                "${first.alignSelf} ${first.justifySelf}"
            }
            ContainerLayoutPlan(
                mode = DomLayoutMode.GRID_OVERLAY,
                placeItemsCss = placeItems,
                childStyles = rawStyles.map { it.copy(alignSelf = "", justifySelf = "") },
            )
        } else {
            ContainerLayoutPlan(
                mode = DomLayoutMode.GRID_OVERLAY,
                childStyles = rawStyles,
            )
        }
    }

    private fun matchesSpaceBetween(
        startEdge: Int,
        freeSpace: Int,
        sizes: IntArray,
        positions: IntArray,
    ): Boolean {
        if (sizes.size < 2 || freeSpace <= 0) return false
        val step = freeSpace.toDouble() / (sizes.size - 1)
        var prefix = 0
        for (i in sizes.indices) {
            val predicted = startEdge + prefix + i * step
            if (abs(positions[i] - predicted) > TOLERANCE_PX) return false
            prefix += sizes[i]
        }
        return true
    }
}
