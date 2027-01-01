/*
 * Copyright 2025 The Android Open Source Project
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

package androidx.compose.ui.viewinterop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ComposeNode
import androidx.compose.runtime.ComposeNodeLifecycleCallback
import androidx.compose.runtime.ReusableComposeNode
import androidx.compose.runtime.currentComposer
import androidx.compose.runtime.currentCompositeKeyHashCode
import androidx.compose.ui.Modifier
import androidx.compose.ui.UiComposable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.materialize
import androidx.compose.ui.node.ComposeUiNode.Companion.SetCompositeKeyHash
import androidx.compose.ui.node.ComposeUiNode.Companion.SetModifier
import androidx.compose.ui.node.ComposeUiNode.Companion.SetResolvedCompositionLocals
import androidx.compose.ui.node.LayoutNode
import androidx.compose.ui.platform.DefaultUiApplier
import kotlinx.browser.document
import org.w3c.dom.HTMLDivElement
import org.w3c.dom.HTMLElement

actual typealias InteropView = Any

internal actual open class InteropViewFactoryHolder : ComposeNodeLifecycleCallback {
    actual open fun getInteropView(): InteropView? = null
    actual override fun onDeactivate() {}
    actual override fun onRelease() {}
    actual override fun onReuse() {}
}

private val InteropNoOp: Any.() -> Unit = {}

private val InteropMeasurePolicy = MeasurePolicy { _, constraints ->
    layout(constraints.minWidth, constraints.minHeight) {}
}

/**
 * Native DOM interop holder for Luta's real-DOM engine.
 * Mounts the caller-created [HTMLElement] directly inside its Compose [LayoutNode]'s DOM host
 * so coordinates, clipping, rounded corners, scroll containers, opacity, and z-order relative
 * to dialogs/popups stay strictly invariant with the Compose scene graph.
 */
internal class DomWebInteropViewHolder<T : HTMLElement>(
    factory: () -> T,
) : InteropViewFactoryHolder() {
    val interopElement: T = factory()

    val wrapperElement: HTMLDivElement = (document.createElement("div") as HTMLDivElement).also { wrapper ->
        wrapper.setAttribute("data-luta-interop", "true")
        wrapper.style.position = "absolute"
        wrapper.style.left = "0px"
        wrapper.style.top = "0px"
        wrapper.style.width = "100%"
        wrapper.style.height = "100%"
        wrapper.style.setProperty("overflow", "hidden")
        wrapper.style.setProperty("pointer-events", "auto")
        wrapper.style.setProperty("touch-action", "auto")
        wrapper.addEventListener("pointerdown", { e -> e.stopPropagation() })
        wrapper.addEventListener("wheel", { e ->
            if (shouldInteropConsumeWheel(wrapper, e)) {
                e.stopPropagation()
            }
        })
        wrapper.addEventListener("touchstart", { e ->
            if (isInteropInteractiveOrScrollable(wrapper, e.target)) {
                e.stopPropagation()
            }
        })
        wrapper.addEventListener("touchmove", { e ->
            if (isInteropInteractiveOrScrollable(wrapper, e.target)) {
                e.stopPropagation()
            }
        })
        wrapper.addEventListener("touchend", { e ->
            if (isInteropInteractiveOrScrollable(wrapper, e.target)) {
                e.stopPropagation()
            }
        })
        interopElement.style.width = "100%"
        interopElement.style.height = "100%"
        interopElement.style.setProperty("pointer-events", "auto")
        wrapper.appendChild(interopElement)
    }

    var updateBlock: (T) -> Unit = InteropNoOp
    var releaseBlock: (T) -> Unit = InteropNoOp
    var resetBlock: ((T) -> Unit)? = null
    private var released: Boolean = false

    fun applyUpdate(block: (T) -> Unit) {
        updateBlock = block
        if (!released) {
            block(interopElement)
        }
    }

    override fun getInteropView(): InteropView = interopElement

    override fun onReuse() {
        released = false
        resetBlock?.invoke(interopElement)
    }

    override fun onDeactivate() {
        wrapperElement.remove()
    }

    override fun onRelease() {
        if (released) return
        released = true
        wrapperElement.remove()
        releaseBlock(interopElement)
    }
}

@Suppress("UNCHECKED_CAST")
private fun <T : HTMLElement> LayoutNode.requireDomInteropHolder(): DomWebInteropViewHolder<T> =
    checkNotNull(interopViewFactoryHolder as? DomWebInteropViewHolder<T>)

/**
 * Composes an [HTMLElement] directly into its Compose [LayoutNode]'s DOM host.
 */
@Composable
@UiComposable
fun <T : HTMLElement> HtmlElementView(
    factory: () -> T,
    modifier: Modifier = Modifier,
    update: (T) -> Unit = InteropNoOp,
    onRelease: (T) -> Unit = InteropNoOp,
    onReset: ((T) -> Unit)? = null,
) {
    val compositeKeyHashCode = currentCompositeKeyHashCode
    val materializedModifier = currentComposer.materialize(modifier)
    val compositionLocalMap = currentComposer.currentCompositionLocalMap

    val nodeFactory: () -> LayoutNode = {
        val holder = DomWebInteropViewHolder(factory)
        LayoutNode().apply {
            interopViewFactoryHolder = holder
            measurePolicy = InteropMeasurePolicy
        }
    }

    if (onReset == null) {
        ComposeNode<LayoutNode, DefaultUiApplier>(
            factory = nodeFactory,
            update = {
                set(compositionLocalMap, SetResolvedCompositionLocals)
                set(materializedModifier, SetModifier)
                set(compositeKeyHashCode.hashCode(), SetCompositeKeyHash)
                set(onRelease) { requireDomInteropHolder<T>().releaseBlock = it }
                set(update) { requireDomInteropHolder<T>().applyUpdate(it) }
            }
        )
    } else {
        ReusableComposeNode<LayoutNode, DefaultUiApplier>(
            factory = nodeFactory,
            update = {
                set(compositionLocalMap, SetResolvedCompositionLocals)
                set(materializedModifier, SetModifier)
                set(compositeKeyHashCode.hashCode(), SetCompositeKeyHash)
                set(onReset) { requireDomInteropHolder<T>().resetBlock = it }
                set(onRelease) { requireDomInteropHolder<T>().releaseBlock = it }
                set(update) { requireDomInteropHolder<T>().applyUpdate(it) }
            }
        )
    }
}

@Deprecated(
    "Use HtmlElementView instead",
    replaceWith = ReplaceWith("HtmlElementView(factory, modifier, update, onRelease, onReset)"),
)
@Composable
@UiComposable
fun <T : HTMLElement> WebElementView(
    factory: () -> T,
    modifier: Modifier = Modifier,
    update: (T) -> Unit = InteropNoOp,
    onRelease: (T) -> Unit = InteropNoOp,
    onReset: ((T) -> Unit)? = null,
) {
    HtmlElementView(
        factory = factory,
        modifier = modifier,
        update = update,
        onRelease = onRelease,
        onReset = onReset,
    )
}

internal class InteropViewGroup(val htmlElement: HTMLElement)

@Suppress("OPT_IN_USAGE")
private fun shouldInteropConsumeWheel(wrapper: HTMLElement, event: org.w3c.dom.events.Event): Boolean = js(
    """(function() {
        var dx = Number(event.deltaX) || 0;
        var dy = Number(event.deltaY) || 0;
        var el = event.target;
        while (el && el !== wrapper.parentElement) {
            if (el.nodeType === 1) {
                var tag = el.tagName ? el.tagName.toLowerCase() : '';
                if (tag === 'iframe' || tag === 'canvas' || tag === 'video') return true;
                var cs = getComputedStyle(el);
                if (dy !== 0 && (cs.overflowY === 'auto' || cs.overflowY === 'scroll')) {
                    if (dy > 0 && el.scrollTop + el.clientHeight < el.scrollHeight - 1) return true;
                    if (dy < 0 && el.scrollTop > 1) return true;
                }
                if (dx !== 0 && (cs.overflowX === 'auto' || cs.overflowX === 'scroll')) {
                    if (dx > 0 && el.scrollLeft + el.clientWidth < el.scrollWidth - 1) return true;
                    if (dx < 0 && el.scrollLeft > 1) return true;
                }
            }
            el = el.parentElement;
        }
        return false;
    })()"""
)

@Suppress("OPT_IN_USAGE")
private fun isInteropInteractiveOrScrollable(wrapper: HTMLElement, target: org.w3c.dom.events.EventTarget?): Boolean = js(
    """(function() {
        var el = target;
        while (el && el !== wrapper.parentElement) {
            if (el.nodeType === 1) {
                var tag = el.tagName ? el.tagName.toLowerCase() : '';
                if (tag === 'input' || tag === 'textarea' || tag === 'select' || tag === 'button' ||
                    tag === 'a' || tag === 'video' || tag === 'audio' || tag === 'iframe' || tag === 'canvas') {
                    return true;
                }
                var cs = getComputedStyle(el);
                if ((cs.overflowY === 'auto' || cs.overflowY === 'scroll') && el.scrollHeight > el.clientHeight + 1) return true;
                if ((cs.overflowX === 'auto' || cs.overflowX === 'scroll') && el.scrollWidth > el.clientWidth + 1) return true;
            }
            el = el.parentElement;
        }
        return false;
    })()"""
)
