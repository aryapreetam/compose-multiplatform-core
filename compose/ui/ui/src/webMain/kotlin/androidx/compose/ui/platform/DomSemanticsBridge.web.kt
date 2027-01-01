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

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.XorDstOverCircle
import androidx.compose.ui.input.pointer.DomPointerBridge
import androidx.compose.ui.node.LayoutNode
import androidx.compose.ui.node.Nodes
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLElement

internal class NodeDomState(
    var initialized: Boolean = false,
    var drawDirty: Boolean = true,
    var layerInvalidated: Boolean = false,
    var subtreeDirty: Boolean = true,
    var layoutDirty: Boolean = true,
    var hasOwnLayer: Boolean = false,
    var hasLayerTransform: Boolean = false,
    var shadowOffsetX: Float = 0f,
    var shadowOffsetY: Float = 0f,
    var lastLocalX: Int = Int.MIN_VALUE,
    var lastLocalY: Int = Int.MIN_VALUE,
    var lastWidth: Int = -1,
    var lastHeight: Int = -1,
    var lastHidden: Boolean = false,
    var lastModifier: Modifier? = null,
    var lastSemanticsGen: Int = -1,
    var isButton: Boolean = false,
    var isCheckbox: Boolean = false,
    var isRadioButton: Boolean = false,
    var isSwitch: Boolean = false,
    var hasBoundClick: Boolean = false,
    var lastBorderWidthPx: Float = 0f,
    var lastLayoutPlan: ContainerLayoutPlan? = null,
    var lastPlanWidth: Int = -1,
    var lastPlanHeight: Int = -1,
    var lastPlanBorderWidthPx: Float = -1f,
    var lastPlanEligible: Boolean = false,
    var lastPlanChildBoxes: List<ChildBox>? = null,
    var lastFlowStyle: ChildFlowStyle? = null,
    var lastXorCircles: List<XorDstOverCircle>? = null,
)

/**
 * Ensures the persistent DOM host element exists for [node] and projects Compose
 * [SemanticsProperties] / [SemanticsActions] onto light-DOM W3C ARIA attributes.
 */
internal fun syncNodeElementAndSemantics(
    node: LayoutNode,
    existing: HTMLElement?,
    state: NodeDomState,
    semanticsGeneration: Int,
    wasPointerActivatedRecently: () -> Boolean,
    onRequestLayoutPass: () -> Unit,
): HTMLElement {
    val config = node.semanticsConfiguration
    val semanticsNode = if (node.nodes.has(Nodes.Semantics)) {
        SemanticsNode(node, mergingEnabled = true)
    } else null
    val mergedConfig = semanticsNode?.config ?: config

    val role = mergedConfig?.getOrNull(SemanticsProperties.Role) ?: config?.getOrNull(SemanticsProperties.Role)
    val isButton = role == Role.Button
    val isCheckbox = role == Role.Checkbox
    val isRadioButton = role == Role.RadioButton
    val isSwitch = role == Role.Switch
    val isTab = role == Role.Tab
    val hasSetProgress = mergedConfig?.contains(SemanticsActions.SetProgress) == true || config?.contains(SemanticsActions.SetProgress) == true
    val isSlider = hasSetProgress
    val isClickable = isCheckbox || isRadioButton || isSwitch || isTab ||
        mergedConfig?.contains(SemanticsActions.OnClick) == true ||
        config?.contains(SemanticsActions.OnClick) == true
    val isInput = config?.contains(SemanticsProperties.EditableText) == true ||
        config?.contains(SemanticsActions.SetText) == true
    val isFocusable = isButton || isClickable || isSlider || isInput ||
        config?.contains(SemanticsProperties.Focused) == true ||
        mergedConfig?.contains(SemanticsProperties.Focused) == true ||
        config?.contains(SemanticsActions.RequestFocus) == true ||
        mergedConfig?.contains(SemanticsActions.RequestFocus) == true
    val isDisabled = mergedConfig?.contains(SemanticsProperties.Disabled) == true ||
        config?.contains(SemanticsProperties.Disabled) == true
    val isDialog = config?.contains(SemanticsProperties.IsDialog) == true ||
        mergedConfig?.contains(SemanticsProperties.IsDialog) == true
    val isPopup = config?.contains(SemanticsProperties.IsPopup) == true ||
        mergedConfig?.contains(SemanticsProperties.IsPopup) == true

    state.isButton = isButton
    state.isCheckbox = isCheckbox
    state.isRadioButton = isRadioButton
    state.isSwitch = isSwitch
    state.lastSemanticsGen = semanticsGeneration

    fun bindSemanticsClick(el: HTMLElement) {
        DomPointerBridge.bindNodeClick(el) { event ->
            // Prevent child clicks from bubbling up to ancestor clickable cards/containers.
            event.stopPropagation()
            // Pointer-driven clicks are handled authoritatively by Compose's PointerInputEventProcessor.
            // Only fall back to SemanticsActions.OnClick for non-pointer activations (assistive tech,
            // keyboard Enter/Space on a focused <button>, or programmatic element.click()).
            val isPointerClick = readClickDetail(event) > 0 || wasPointerActivatedRecently()
            if (isPointerClick) {
                return@bindNodeClick
            }
            val liveConfig = node.semanticsConfiguration
            val liveMerged = if (node.nodes.has(Nodes.Semantics)) {
                SemanticsNode(node, mergingEnabled = true).config
            } else liveConfig
            if (liveConfig?.contains(SemanticsProperties.Disabled) == true ||
                liveMerged?.contains(SemanticsProperties.Disabled) == true
            ) {
                return@bindNodeClick
            }
            liveConfig?.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
                ?: liveMerged?.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
            onRequestLayoutPass()
        }
        state.hasBoundClick = true
    }

    val desiredTag = if (isButton) "button" else "div"
    val tagMismatch = existing != null && existing.tagName.lowercase() != desiredTag
    val element = if (existing == null || tagMismatch) {
        val created = (document.createElement(desiredTag) as HTMLElement).also { el ->
            el.setAttribute("data-luta-node", node.semanticsId.toString())
            el.style.position = "absolute"
            el.style.left = "0px"
            el.style.top = "0px"
            el.style.boxSizing = "border-box"
            el.style.padding = "0px"
            if (isButton) {
                el.style.border = "none"
                el.style.backgroundColor = "transparent"
            }
        }
        if (existing != null) {
            while (existing.firstChild != null) {
                created.appendChild(existing.firstChild!!)
            }
            existing.parentElement?.replaceChild(created, existing)
            state.initialized = false
            state.drawDirty = true
            state.lastLayoutPlan = null
            state.lastFlowStyle = null
            state.hasBoundClick = false
        }
        created
    } else {
        existing
    }

    // Keep data-luta-node synchronized even after LazyColumn / SubcomposeLayout node recycling.
    val expectedId = node.semanticsId.toString()
    if (element.getAttribute("data-luta-node") != expectedId) {
        element.setAttribute("data-luta-node", expectedId)
    }

    if (isInput) {
        if (state.hasBoundClick) {
            DomPointerBridge.unbindNodeClick(element)
            state.hasBoundClick = false
        }
        element.setAttribute("role", "textbox")
        element.style.cursor = if (isDisabled) "default" else "text"
        element.style.setProperty("pointer-events", "auto")
    } else if (isButton) {
        element.setAttribute("type", "button")
        element.style.padding = "0px"
        element.style.cursor = if (isDisabled) "default" else "pointer"
        element.style.setProperty("pointer-events", "auto")
        if (!state.hasBoundClick) {
            bindSemanticsClick(element)
        }
    } else if (isSlider) {
        if (state.hasBoundClick) {
            DomPointerBridge.unbindNodeClick(element)
            state.hasBoundClick = false
        }
        element.setAttribute("role", "slider")
        element.style.cursor = if (isDisabled) "default" else "pointer"
        element.style.setProperty("pointer-events", "auto")
    } else if (isClickable) {
        element.style.cursor = if (isDisabled) "default" else "pointer"
        element.style.setProperty("pointer-events", "auto")
        when {
            isCheckbox -> element.setAttribute("role", "checkbox")
            isRadioButton -> element.setAttribute("role", "radio")
            isSwitch -> element.setAttribute("role", "switch")
            isTab -> element.setAttribute("role", "tab")
        }
        if (!state.hasBoundClick) {
            bindSemanticsClick(element)
        }
    } else {
        if (state.hasBoundClick) {
            DomPointerBridge.unbindNodeClick(element)
            state.hasBoundClick = false
        }
        element.style.cursor = ""
        element.style.setProperty("pointer-events", "none")
    }

    if (isFocusable && !isDisabled && !isButton) {
        element.tabIndex = 0
    } else if (!isButton && element.hasAttribute("tabindex")) {
        element.removeAttribute("tabindex")
    }
    if (isButton) {
        if (isDisabled) {
            element.setAttribute("disabled", "")
        } else {
            element.removeAttribute("disabled")
        }
    }

    val testTag = config?.getOrNull(SemanticsProperties.TestTag) ?: mergedConfig?.getOrNull(SemanticsProperties.TestTag)
    if (!testTag.isNullOrEmpty()) {
        element.setAttribute("data-testid", testTag)
    } else {
        element.removeAttribute("data-testid")
    }

    if (isButton || isSlider || isClickable) {
        element.setAttribute("data-luta-clickable", "true")
    } else {
        element.removeAttribute("data-luta-clickable")
    }

    val contentDescList = config?.getOrNull(SemanticsProperties.ContentDescription)
        ?: mergedConfig?.getOrNull(SemanticsProperties.ContentDescription)
    val contentDesc = contentDescList?.filter { it.isNotEmpty() }?.joinToString(", ")
    if (!contentDesc.isNullOrEmpty()) {
        element.setAttribute("aria-label", contentDesc)
    } else {
        element.removeAttribute("aria-label")
    }

    val stateDesc = config?.getOrNull(SemanticsProperties.StateDescription)
        ?: mergedConfig?.getOrNull(SemanticsProperties.StateDescription)
    if (!stateDesc.isNullOrEmpty()) {
        element.setAttribute("aria-description", stateDesc)
    } else {
        element.removeAttribute("aria-description")
    }

    val hasError = config?.contains(SemanticsProperties.Error) == true ||
        mergedConfig?.contains(SemanticsProperties.Error) == true
    if (hasError) {
        element.setAttribute("aria-invalid", "true")
    } else {
        element.removeAttribute("aria-invalid")
    }

    val liveRegion = config?.getOrNull(SemanticsProperties.LiveRegion)
        ?: mergedConfig?.getOrNull(SemanticsProperties.LiveRegion)
    when (liveRegion) {
        LiveRegionMode.Assertive -> element.setAttribute("aria-live", "assertive")
        LiveRegionMode.Polite -> element.setAttribute("aria-live", "polite")
        else -> element.removeAttribute("aria-live")
    }

    @Suppress("DEPRECATION")
    val isHiddenFromA11y = config?.contains(SemanticsProperties.HideFromAccessibility) == true ||
        config?.contains(SemanticsProperties.InvisibleToUser) == true
    if (isHiddenFromA11y) {
        element.setAttribute("aria-hidden", "true")
    } else {
        element.removeAttribute("aria-hidden")
    }

    val isHeading = config?.contains(SemanticsProperties.Heading) == true ||
        mergedConfig?.contains(SemanticsProperties.Heading) == true

    if (isCheckbox) {
        element.setAttribute("role", "checkbox")
        val toggleState = mergedConfig?.getOrNull(SemanticsProperties.ToggleableState)
            ?: config?.getOrNull(SemanticsProperties.ToggleableState)
        val isSelected = mergedConfig?.getOrNull(SemanticsProperties.Selected)
            ?: config?.getOrNull(SemanticsProperties.Selected)
        val isChecked = if (toggleState != null) {
            toggleState == ToggleableState.On
        } else {
            isSelected == true
        }
        element.setAttribute("aria-checked", isChecked.toString())
        element.setAttribute("data-luta-checked", isChecked.toString())
    } else if (isRadioButton) {
        element.setAttribute("role", "radio")
        val selected = mergedConfig?.getOrNull(SemanticsProperties.Selected)
            ?: config?.getOrNull(SemanticsProperties.Selected) ?: false
        element.setAttribute("aria-checked", selected.toString())
        element.setAttribute("data-luta-checked", selected.toString())
    } else if (isSwitch) {
        element.setAttribute("role", "switch")
        val toggleState = mergedConfig?.getOrNull(SemanticsProperties.ToggleableState)
            ?: config?.getOrNull(SemanticsProperties.ToggleableState)
        val isChecked = toggleState == ToggleableState.On
        element.setAttribute("aria-checked", isChecked.toString())
        element.setAttribute("data-luta-checked", isChecked.toString())
    } else if (isTab) {
        element.setAttribute("role", "tab")
        val selected = mergedConfig?.getOrNull(SemanticsProperties.Selected)
            ?: config?.getOrNull(SemanticsProperties.Selected) ?: false
        element.setAttribute("aria-selected", selected.toString())
    } else if (isButton) {
        element.setAttribute("role", "button")
    } else if (role == Role.Image) {
        element.setAttribute("role", "img")
    } else if (role == Role.DropdownList) {
        element.setAttribute("role", "combobox")
    } else if (role == Role.ValuePicker) {
        element.setAttribute("role", "spinbutton")
    } else if (role == Role.Carousel) {
        element.setAttribute("role", "region")
    } else if (isHeading) {
        element.setAttribute("role", "heading")
    } else if (isDialog) {
        element.setAttribute("role", "dialog")
    }

    if (isDialog) {
        element.setAttribute("aria-modal", "true")
        element.setAttribute("data-luta-overlay", "dialog")
    } else if (isPopup) {
        element.removeAttribute("aria-modal")
        element.setAttribute("data-luta-overlay", "popup")
    } else {
        element.removeAttribute("aria-modal")
        element.removeAttribute("data-luta-overlay")
    }

    if (!isTab && !isCheckbox && !isRadioButton && !isSwitch) {
        val selectedAttr = config?.getOrNull(SemanticsProperties.Selected)
            ?: mergedConfig?.getOrNull(SemanticsProperties.Selected)
        if (selectedAttr != null) {
            element.setAttribute("aria-selected", selectedAttr.toString())
        } else {
            element.removeAttribute("aria-selected")
        }
    }

    if (isSlider) {
        element.setAttribute("role", "slider")
        val rangeInfo = mergedConfig?.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
            ?: config?.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
        if (rangeInfo != null && rangeInfo != ProgressBarRangeInfo.Indeterminate) {
            element.setAttribute("aria-valuemin", rangeInfo.range.start.toString())
            element.setAttribute("aria-valuemax", rangeInfo.range.endInclusive.toString())
            element.setAttribute("aria-valuenow", rangeInfo.current.toString())
        }
    } else if (mergedConfig?.contains(SemanticsProperties.ProgressBarRangeInfo) == true || config?.contains(SemanticsProperties.ProgressBarRangeInfo) == true) {
        element.setAttribute("role", "progressbar")
        val rangeInfo = mergedConfig?.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
            ?: config?.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
        if (rangeInfo != null && rangeInfo != ProgressBarRangeInfo.Indeterminate) {
            element.setAttribute("aria-valuemin", rangeInfo.range.start.toString())
            element.setAttribute("aria-valuemax", rangeInfo.range.endInclusive.toString())
            element.setAttribute("aria-valuenow", rangeInfo.current.toString())
        }
    }

    if (isDisabled) {
        element.setAttribute("aria-disabled", "true")
    } else {
        element.removeAttribute("aria-disabled")
    }
    if (isInput) {
        element.setAttribute("role", "textbox")
        element.style.cursor = if (isDisabled) "default" else "text"
        element.style.setProperty("pointer-events", "auto")
    } else if (isButton || isSlider || isClickable) {
        element.style.cursor = if (isDisabled) "default" else "pointer"
    }

    return element
}

@Suppress("OPT_IN_USAGE")
private fun readClickDetail(event: org.w3c.dom.events.Event): Int =
    js("(typeof event.detail === 'number' ? event.detail : 0) | 0")
