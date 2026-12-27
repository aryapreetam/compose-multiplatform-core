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

import androidx.collection.IntObjectMap
import androidx.collection.MutableIntObjectMap
import androidx.collection.mutableIntObjectMapOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.HostDefaultKey
import androidx.compose.runtime.HostDefaultProvider
import androidx.compose.runtime.LocalHostDefaultProvider
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.retain.ForgetfulRetainedValuesStore
import androidx.compose.runtime.retain.RetainedValuesStore
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.layout.RootMeasurePolicy
import androidx.compose.ui.autofill.Autofill
import androidx.compose.ui.autofill.AutofillManager
import androidx.compose.ui.autofill.AutofillTree
import androidx.compose.ui.autofill.toHtmlAutocompleteToken
import androidx.compose.ui.draganddrop.DragAndDropManager
import androidx.compose.ui.draganddrop.DragAndDropNode
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusOwner
import androidx.compose.ui.focus.FocusOwnerImpl
import androidx.compose.ui.focus.PlatformFocusOwner
import androidx.compose.ui.geometry.MutableRect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.ReusableGraphicsLayerScope
import androidx.compose.ui.graphics.layer.DomGraphicsContext
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.toDomCssFilterString
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.pointer.BrowserCursor
import androidx.compose.ui.input.pointer.EmptyPointerKeyboardModifiers
import androidx.compose.ui.input.pointer.InternalPointerEvent
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerIconService
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputEvent
import androidx.compose.ui.input.pointer.PointerInputEventData
import androidx.compose.ui.input.pointer.PointerInputEventProcessor
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.PositionCalculator
import androidx.compose.ui.input.pointer.composeButtons
import androidx.compose.ui.input.pointer.composeButton
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.modifier.ModifierLocalManager
import androidx.compose.ui.node.LayoutNode
import androidx.compose.ui.node.LayoutNodeDrawScope
import androidx.compose.ui.node.MeasureAndLayoutDelegate
import androidx.compose.ui.node.Nodes
import androidx.compose.ui.node.NodeCoordinator
import androidx.compose.ui.node.OwnedLayer
import androidx.compose.ui.node.Owner
import androidx.compose.ui.node.OwnerSnapshotObserver
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.node.requireLayoutNode
import androidx.compose.ui.semantics.EmptySemanticsModifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.DomFontRegistry
import androidx.compose.ui.viewinterop.DomWebInteropViewHolder
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SAVED_STATE_REGISTRY_OWNER_KEY
import androidx.lifecycle.SavedStateViewModelFactory
import androidx.lifecycle.VIEW_MODEL_STORE_OWNER_KEY
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.lifecycle.viewmodel.compose.ViewModelStoreOwnerHostDefaultKey
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationEventDispatcherOwnerHostDefaultKey
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.compose.LocalSavedStateRegistryOwner
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.input.pointer.DomPointerBridge
import androidx.compose.ui.spatial.RectManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.DomCanvas
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.window.ComposeViewportConfiguration
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextInputService
import kotlin.math.abs
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.InteropView
import kotlin.coroutines.CoroutineContext
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import androidx.compose.ui.SessionMutex
import androidx.compose.runtime.snapshots.Snapshot
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.MouseEvent
import org.w3c.dom.events.KeyboardEvent
import androidx.compose.ui.input.key.toComposeEvent

private val LocalLutaHmrGeneration = staticCompositionLocalOf { 0 }

@OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
internal class DomComposeOwner(
    val rootContainer: HTMLElement,
    override val density: Density = Density(1f),
    val isPopup: Boolean = false,
    val initialSavedState: Map<String, List<Any?>>? = null,
    val configuration: ComposeViewportConfiguration = ComposeViewportConfiguration(),
) : Owner {
    private val runtimeRegistered: Unit = registerDomComposeImplementation()
    private val insetsManager: WebWindowInsetsManager? =
        if (!isPopup && configuration.enableBrowserWindowInsets) {
            WebWindowInsetsManager({ density }, rootContainer)
        } else {
            null
        }
    override val taskDispatchers: TaskDispatchers = object : TaskDispatchers {
        override val Default = Dispatchers.Default
        override val IO = Dispatchers.Default
    }
    override val localeList: LocaleList
        get() = LocaleList.current
    override val uriHandler: UriHandler
        get() = DomUriHandler
    val saveableStateRegistry: SaveableStateRegistry = SaveableStateRegistry(
        restoredValues = initialSavedState,
        canBeSaved = { true }
    )
    var onPopupLayoutChange: ((width: Int, height: Int) -> Unit)? = null
    override val root: LayoutNode = LayoutNode().apply { measurePolicy = RootMeasurePolicy }
    private val _layoutNodes: MutableIntObjectMap<LayoutNode> = mutableIntObjectMapOf()
    override val layoutNodes: IntObjectMap<LayoutNode> get() = _layoutNodes

    override val sharedDrawScope: LayoutNodeDrawScope = LayoutNodeDrawScope()
    override val rootForTest: RootForTest
        get() = error("RootForTest is not supported in DomComposeOwner")

    override val hapticFeedBack: HapticFeedback = object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {}
    }

    override val inputModeManager: InputModeManager = object : InputModeManager {
        override val inputMode: InputMode = InputMode.Touch
        override fun requestInputMode(inputMode: InputMode): Boolean = true
    }

    override val clipboard: Clipboard = createPlatformClipboard()

    @Suppress("DEPRECATION")
    override val clipboardManager: ClipboardManager = object : ClipboardManager {
        private var cachedPlainText: AnnotatedString? = null

        override fun getText(): AnnotatedString? = cachedPlainText

        override fun setText(annotatedString: AnnotatedString) {
            cachedPlainText = annotatedString
            coroutineScope.launch {
                try {
                    clipboard.setClipEntry(createPlainTextClipEntry(annotatedString.text))
                } catch (_: Throwable) {
                }
            }
        }

        override fun hasText(): Boolean = !cachedPlainText?.text.isNullOrEmpty()

        override fun getClip(): ClipEntry? =
            cachedPlainText?.let { createPlainTextClipEntry(it.text) }

        override fun setClip(clipEntry: ClipEntry?) {
            coroutineScope.launch {
                try {
                    clipboard.setClipEntry(clipEntry)
                } catch (_: Throwable) {
                }
            }
        }
    }

    override val accessibilityManager: AccessibilityManager = object : AccessibilityManager {
        override fun calculateRecommendedTimeoutMillis(
            originalTimeoutMillis: Long,
            containsIcons: Boolean,
            containsText: Boolean,
            containsControls: Boolean
        ): Long = originalTimeoutMillis
    }

    override val graphicsContext: GraphicsContext = DomGraphicsContext()

    override val textToolbar: TextToolbar = WebTextToolbar()

    @Suppress("DEPRECATION")
    override val autofillTree: AutofillTree = AutofillTree()
    @Suppress("DEPRECATION")
    override val autofill: Autofill? = null
    override val autofillManager: AutofillManager = object : AutofillManager() {
        override fun commit() {
            domTextInputService.commitActiveForm()
        }

        override fun cancel() {
            domTextInputService.blurIme()
        }
    }

    private var activeEditableRootNode: LayoutNode? = null
    private var activeInnerEditableNode: LayoutNode? = null
    private var activeCapturedEditableTextStyle: androidx.compose.ui.graphics.DomTextPaintStyle? = null

    private val domTextInputService = DomTextInputService(
        rootContainer = rootContainer,
        onStateCommitted = {
            Snapshot.sendApplyNotifications()
            requestLayoutPass()
        },
        onForwardKeyEvent = { ke -> dispatchComposeKeyEvent(ke) },
        onNativeBlur = { clearFocusFromNativeBlur() },
    )
    @Suppress("DEPRECATION")
    override val textInputService: TextInputService = TextInputService(domTextInputService)

    override val softwareKeyboardController: SoftwareKeyboardController =
        DelegatingSoftwareKeyboardController(textInputService)

    override val pointerIconService: PointerIconService = object : PointerIconService {
        private var currentIcon: PointerIcon = PointerIcon.Default

        override fun getIcon(): PointerIcon = currentIcon

        override fun setIcon(value: PointerIcon?) {
            val icon = value ?: PointerIcon.Default
            currentIcon = icon
            rootContainer.style.cursor = when (icon) {
                is BrowserCursor -> icon.id
                PointerIcon.Hand -> "pointer"
                PointerIcon.Text -> "text"
                PointerIcon.Crosshair -> "crosshair"
                else -> "default"
            }
        }

        override fun getStylusHoverIcon(): PointerIcon? = null
        override fun setStylusHoverIcon(value: PointerIcon?) {}
    }

    override val semanticsOwner: SemanticsOwner =
        SemanticsOwner(root, EmptySemanticsModifier(), _layoutNodes)

    private val platformFocusOwner = object : PlatformFocusOwner {
        override fun requestOwnerFocus(focusDirection: FocusDirection?, previouslyFocusedRect: Rect?): Boolean = true
        override fun clearOwnerFocus() {}
        override fun moveFocusInChildren(focusDirection: FocusDirection): Boolean = false
        override fun getEmbeddedViewFocusRect(): Rect? = null
    }

    override val focusOwner: FocusOwner = FocusOwnerImpl(platformFocusOwner, this)

    private val windowInfoImpl = WindowInfoImpl().apply {
        isWindowFocused = true
    }

    override val windowInfo: WindowInfo get() = windowInfoImpl

    private fun syncWindowInfoSize(): Pair<Int, Int> {
        val w = (if (!isPopup && rootContainer.clientWidth > 0) rootContainer.clientWidth else window.innerWidth).coerceAtLeast(0)
        val h = (if (!isPopup && rootContainer.clientHeight > 0) rootContainer.clientHeight else window.innerHeight).coerceAtLeast(0)
        val nextSize = IntSize(w, h)
        if (windowInfoImpl.containerSize != nextSize) {
            windowInfoImpl.containerSize = nextSize
            windowInfoImpl.containerDpSize = with(density) {
                DpSize(w.toDp(), h.toDp())
            }
        }
        return w to h
    }

    override val retainedValuesStore: RetainedValuesStore = ForgetfulRetainedValuesStore
    override val rectManager: RectManager = RectManager()

    @Suppress("DEPRECATION")
    override val fontLoader: Font.ResourceLoader = object : Font.ResourceLoader {
        override fun load(font: Font): Any = font
    }

    override val fontFamilyResolver: FontFamily.Resolver = createFontFamilyResolver()
    override val layoutDirection: LayoutDirection = LayoutDirection.Ltr
    override var showLayoutBounds: Boolean = false
    override val snapshotObserver: OwnerSnapshotObserver = OwnerSnapshotObserver { it.invoke() }
    override val modifierLocalManager: ModifierLocalManager = ModifierLocalManager(this)

    private val coroutineJob = Job()
    override val coroutineContext: CoroutineContext = Dispatchers.Main + coroutineJob + DomFrameClock
    private val coroutineScope = CoroutineScope(coroutineContext)

    override val dragAndDropManager: DragAndDropManager = object : DragAndDropManager {
        override val modifier: Modifier = Modifier
        override val isRequestDragAndDropTransferRequired: Boolean = false
        override fun requestDragAndDropTransfer(node: DragAndDropNode, offset: Offset) {}
        override fun registerTargetInterest(target: DragAndDropTarget) {}
        override fun isInterestedTarget(target: DragAndDropTarget): Boolean = false
    }

    override val measureIteration: Long get() = 1L

    override val viewConfiguration: ViewConfiguration = object : ViewConfiguration {
        override val longPressTimeoutMillis: Long get() = 500L
        override val doubleTapTimeoutMillis: Long get() = 300L
        override val doubleTapMinTimeMillis: Long get() = 40L
        override val touchSlop: Float get() = 18f
        override val minimumTouchTargetSize: DpSize get() = DpSize(48.dp, 48.dp)
    }

    // Maps each LayoutNode to its persistent DOM container and optional decoupled shadow sibling
    private val nodeDomMap = mutableMapOf<LayoutNode, HTMLElement>()
    private class NodeDomState(
        var initialized: Boolean = false,
        var drawDirty: Boolean = true,
        var layerInvalidated: Boolean = false,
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
        var lastBorderWidthPx: Float = 0f,
        var lastLayoutPlan: ContainerLayoutPlan? = null,
        var lastFlowStyle: ChildFlowStyle? = null,
        var lastXorCircles: List<androidx.compose.ui.graphics.XorDstOverCircle>? = null,
    )

    private var currentDrawingUsesFlowPosition: Boolean = false

    private val nodeStateMap = mutableMapOf<LayoutNode, NodeDomState>()
    private val shadowDomMap = mutableMapOf<LayoutNode, HTMLElement>()
    internal var windowOffset: IntOffset = IntOffset.Zero
    private var semanticsGeneration: Int = 0
    private var currentDrawingElement: HTMLElement? = null
    private var currentDrawingNode: LayoutNode? = null
    private var currentDrawingTargetContainer: HTMLElement? = null
    private var currentDrawingLocalOffset: IntOffset = IntOffset.Zero
    private var currentDrawingUsedDecoupledShadow: Boolean = false
    private var currentDrawingNodeHasShadow: Boolean = false
    private var currentDrawingHasOuterClip: Boolean = false
    private var currentDrawingHasLayerTransform: Boolean = false
    private var currentDrawingAccumAlpha: Float = 1f

    private fun applyContainerLayoutPlan(
        hostEl: HTMLElement,
        state: NodeDomState,
        plan: ContainerLayoutPlan,
    ) {
        if (plan == state.lastLayoutPlan) return
        state.lastLayoutPlan = plan
        // Clear all flex and grid properties before writing the next mode so removing longhands
        // (e.g. align-items) never strips values set via shorthands (e.g. place-items).
        hostEl.style.removeProperty("flex-direction")
        hostEl.style.removeProperty("flex-wrap")
        hostEl.style.removeProperty("justify-content")
        hostEl.style.removeProperty("align-items")
        hostEl.style.removeProperty("justify-items")
        hostEl.style.removeProperty("gap")
        hostEl.style.removeProperty("grid-template-columns")
        hostEl.style.removeProperty("grid-template-rows")
        hostEl.style.removeProperty("place-items")

        when (plan.mode) {
            DomLayoutMode.FLEX_ROW, DomLayoutMode.FLEX_COLUMN -> {
                hostEl.style.display = "flex"
                hostEl.style.setProperty("flex-direction", plan.flexDirection)
                hostEl.style.setProperty("flex-wrap", "nowrap")
                hostEl.style.setProperty("justify-content", plan.justifyContent)
                hostEl.style.setProperty("align-items", plan.alignItems)
                hostEl.style.setProperty("gap", "${plan.gapPx}px")
                hostEl.style.padding = "${plan.padTopPx}px ${plan.padRightPx}px ${plan.padBottomPx}px ${plan.padLeftPx}px"
                hostEl.setAttribute(
                    "data-luta-layout",
                    if (plan.mode == DomLayoutMode.FLEX_ROW) "flex-row" else "flex-column",
                )
            }
            DomLayoutMode.GRID_OVERLAY -> {
                hostEl.style.display = "grid"
                hostEl.style.setProperty("grid-template-columns", "minmax(0, 1fr)")
                hostEl.style.setProperty("grid-template-rows", "minmax(0, 1fr)")
                if (plan.placeItemsCss.isNotEmpty()) {
                    hostEl.style.setProperty("place-items", plan.placeItemsCss)
                }
                hostEl.style.padding = "${plan.padTopPx}px ${plan.padRightPx}px ${plan.padBottomPx}px ${plan.padLeftPx}px"
                hostEl.setAttribute("data-luta-layout", "grid")
            }
            DomLayoutMode.ABSOLUTE -> {
                if (!state.lastHidden) {
                    hostEl.style.display = ""
                }
                hostEl.style.padding = "0px"
                hostEl.removeAttribute("data-luta-layout")
            }
        }
    }

    private fun computeLayoutOffsetRelativeToParentOuter(node: LayoutNode): IntOffset {
        val parent = node.parent ?: return node.outerCoordinator.position
        val parentOuter = parent.outerCoordinator
        var x = node.outerCoordinator.position.x
        var y = node.outerCoordinator.position.y
        var curr: NodeCoordinator? = node.outerCoordinator.wrappedBy
        while (curr != null && curr !== parentOuter) {
            x += curr.position.x
            y += curr.position.y
            curr = curr.wrappedBy
        }
        return IntOffset(x, y)
    }
    private val measureAndLayoutDelegate = MeasureAndLayoutDelegate(root)
    private val pointerInputEventProcessor = PointerInputEventProcessor(root)
    private val endApplyChangesListeners = mutableListOf<() -> Unit>()

    private val domArchitectureComponentsOwner = object :
        LifecycleOwner,
        ViewModelStoreOwner,
        HasDefaultViewModelProviderFactory,
        NavigationEventDispatcherOwner,
        SavedStateRegistryOwner {
        val registry: LifecycleRegistry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
        override val viewModelStore: ViewModelStore = ViewModelStore()
        override val navigationEventDispatcher: NavigationEventDispatcher = NavigationEventDispatcher()
        private val savedStateController = SavedStateRegistryController.create(this)
        override val savedStateRegistry: SavedStateRegistry
            get() = savedStateController.savedStateRegistry
        override val defaultViewModelProviderFactory = SavedStateViewModelFactory()
        override val defaultViewModelCreationExtras: CreationExtras = MutableCreationExtras().also {
            it[SAVED_STATE_REGISTRY_OWNER_KEY] = this
            it[VIEW_MODEL_STORE_OWNER_KEY] = this
        }

        init {
            savedStateController.performAttach()
            savedStateController.performRestore(null)
        }
    }

    private val domHostDefaultProvider = object : HostDefaultProvider {
        // Note: https://youtrack.jetbrains.com/issue/KT-85051
        // Potentially unsafe casts are intentional here.
        @Suppress("UNCHECKED_CAST")
        override fun <T> getHostDefault(key: HostDefaultKey<T>): T = when (key) {
            NavigationEventDispatcherOwnerHostDefaultKey -> domArchitectureComponentsOwner
            ViewModelStoreOwnerHostDefaultKey -> domArchitectureComponentsOwner
            else -> null
        } as T
    }

    private val recomposer = Recomposer(coroutineContext)
    private val composition = Composition(DefaultUiApplier(root), recomposer)
    private val rootContentState = mutableStateOf<@Composable () -> Unit>({})
    private val hmrGeneration = mutableIntStateOf(0)
    private var isContentMounted = false
    private var isHmrUpdateActive = false
    private var hasRecoveredCurrentHmrSwap = false
    var isDisposed: Boolean = false
        private set
    var onHmrRecompositionFailure: (() -> Unit)? = null
    private var isLayoutPassScheduled = false
    private var isSyncingDom = false
    private var unregisterFontLoadedListener: (() -> Unit)? = null
    private var lastPointerUpTimestamp: Double = 0.0
    private val onCommitAffectingDraw: (LayoutNode) -> Unit = { node ->
        nodeStateMap[node]?.drawDirty = true
        requestLayoutPass()
    }

    private var onResizeListener: ((org.w3c.dom.events.Event) -> Unit)? = null
    private var onWindowFocusListener: ((org.w3c.dom.events.Event) -> Unit)? = null
    private var onWindowBlurListener: ((org.w3c.dom.events.Event) -> Unit)? = null
    private var onKeyListener: ((org.w3c.dom.events.Event) -> Unit)? = null
    private var onCopyCaptureListener: ((org.w3c.dom.events.Event) -> Unit)? = null
    private var onPointerDownListener: ((org.w3c.dom.events.Event) -> Unit)? = null
    private var onMouseDownListener: ((org.w3c.dom.events.Event) -> Unit)? = null
    private var onPointerMoveListener: ((org.w3c.dom.events.Event) -> Unit)? = null
    private var onPointerUpListener: ((org.w3c.dom.events.Event) -> Unit)? = null
    private var onPointerCancelListener: ((org.w3c.dom.events.Event) -> Unit)? = null
    private var onWheelListener: ((org.w3c.dom.events.Event) -> Unit)? = null
    private var darkModeMediaQuery: org.w3c.dom.MediaQueryList? = null
    private var onDarkModeChangeListener: ((org.w3c.dom.events.Event) -> Unit)? = null
    private val systemThemeState = mutableStateOf(detectSystemTheme())

    init {
        ensureBaseDomStyles()
        snapshotObserver.startObserving()
        root.layoutDirection = layoutDirection
        root.modifier = Modifier
            .then(focusOwner.modifier)
            .then(dragAndDropManager.modifier)
        root.attach(this)
        _layoutNodes[root.semanticsId] = root
        if (!isPopup) {
            if (rootContainer.style.position.isEmpty()) {
                rootContainer.style.position = "relative"
            }
            rootContainer.style.setProperty("overflow", "clip")
        }

        syncWindowInfoSize()
        val onResize: (org.w3c.dom.events.Event) -> Unit = {
            syncWindowInfoSize()
            insetsManager?.onCanvasResized(rootContainer)
            Snapshot.sendApplyNotifications()
            requestLayoutPass()
        }
        onResizeListener = onResize
        window.addEventListener("resize", onResize)

        val onWinFocus: (org.w3c.dom.events.Event) -> Unit = {
            if (!windowInfoImpl.isWindowFocused) {
                windowInfoImpl.isWindowFocused = true
                Snapshot.sendApplyNotifications()
                requestLayoutPass()
            }
        }
        val onWinBlur: (org.w3c.dom.events.Event) -> Unit = {
            if (windowInfoImpl.isWindowFocused) {
                windowInfoImpl.isWindowFocused = false
                Snapshot.sendApplyNotifications()
                requestLayoutPass()
            }
        }
        onWindowFocusListener = onWinFocus
        onWindowBlurListener = onWinBlur
        window.addEventListener("focus", onWinFocus)
        window.addEventListener("blur", onWinBlur)

        setupSystemThemeObserver()
        setupPointerEvents()
        setupKeyboardEvents()

        domArchitectureComponentsOwner.registry.currentState = Lifecycle.State.RESUMED
        unregisterFontLoadedListener = DomFontRegistry.addOnFontLoadedListener {
            invalidateTreeForFontLoad(root)
            requestLayoutPass()
        }
    }

    private fun invalidateTreeForFontLoad(node: LayoutNode) {
        nodeStateMap[node]?.drawDirty = true
        node.invalidateMeasurements()
        val children = node.children
        for (i in 0 until children.size) {
            invalidateTreeForFontLoad(children[i])
        }
    }

    private fun detectSystemTheme(): SystemTheme {
        return try {
            if (window.matchMedia("(prefers-color-scheme: dark)").matches) {
                SystemTheme.Dark
            } else {
                SystemTheme.Light
            }
        } catch (_: Throwable) {
            SystemTheme.Light
        }
    }

    private fun setupSystemThemeObserver() {
        try {
            val mq = window.matchMedia("(prefers-color-scheme: dark)")
            darkModeMediaQuery = mq
            val listener: (org.w3c.dom.events.Event) -> Unit = {
                systemThemeState.value = if (mq.matches) SystemTheme.Dark else SystemTheme.Light
                Snapshot.sendApplyNotifications()
                requestLayoutPass()
            }
            onDarkModeChangeListener = listener
            mq.addEventListener("change", listener)
        } catch (_: Throwable) {
            // Headless or restricted environment without matchMedia
        }
    }

    private fun clearFocusFromNativeBlur() {
        val activeFocus = focusOwner.activeFocusTargetNode
        val currentFocusedRoot = if (activeFocus != null && activeFocus.node.isAttached) {
            activeFocus.requireLayoutNode()
        } else null
        // Clear Compose focus only if it still points at the editable root whose native <input>
        // blurred; if a pointer tap or Tab already moved focus to another Compose target whose
        // async textInputSession coroutine hasn't started yet, preserve the new focus target.
        if (currentFocusedRoot != null && currentFocusedRoot === activeEditableRootNode) {
            focusOwner.clearFocus(force = false)
            Snapshot.sendApplyNotifications()
            drainEndApplyChangesListeners()
            requestLayoutPass()
        }
    }

    private fun dispatchComposeKeyEvent(ke: KeyboardEvent): Boolean {
        return try {
            drainEndApplyChangesListeners()
            val composeEvent = ke.toComposeEvent()
            val consumed = focusOwner.dispatchKeyEvent(composeEvent)
            Snapshot.sendApplyNotifications()
            drainEndApplyChangesListeners()
            requestLayoutPass()
            consumed
        } catch (_: Throwable) {
            // Prevent unattached virtual key nodes from interrupting the runtime
            false
        }
    }

    private fun setupKeyboardEvents() {
        val onKey: (org.w3c.dom.events.Event) -> Unit = { e ->
            val ke = e as? KeyboardEvent
            if (
                ke != null &&
                !ke.defaultPrevented &&
                !domTextInputService.isComposing &&
                !isImeComposingKey(ke)
            ) {
                val activeTag = document.activeElement?.tagName?.lowercase()
                if (activeTag != "input" && activeTag != "textarea") {
                    if (dispatchComposeKeyEvent(ke)) {
                        ke.preventDefault()
                    }
                }
            }
        }
        onKeyListener = onKey
        window.addEventListener("keydown", onKey)
        window.addEventListener("keyup", onKey)
        val onCopyCapture: (org.w3c.dom.events.Event) -> Unit = { e ->
            if (hasStaticDomTextSelection(rootContainer)) {
                e.stopPropagation()
            }
        }
        onCopyCaptureListener = onCopyCapture
        rootContainer.addEventListener("copy", onCopyCapture, true)
    }

    private fun setupPointerEvents() {
        var isPointerDown = false

        fun sendPointer(e: MouseEvent, eventType: PointerEventType) {
            val rect = rootContainer.getBoundingClientRect()
            val x = (e.clientX - rect.left).toFloat()
            val y = (e.clientY - rect.top).toFloat()
            val isDown = eventType == PointerEventType.Press || (eventType == PointerEventType.Move && (isPointerDown || e.buttons.toInt() > 0))
            val pointerData = PointerInputEventData(
                id = PointerId(0),
                uptime = window.performance.now().toLong(),
                positionOnScreen = Offset(x, y),
                position = Offset(x, y),
                down = isDown,
                pressure = if (isDown) 1f else 0f,
                type = PointerType.Mouse,
                panGestureOffset = Offset.Zero,
                scaleGestureFactor = 1f,
            )
            val pointerInputEvent = PointerInputEvent(
                eventType = eventType,
                uptime = window.performance.now().toLong(),
                pointers = listOf(pointerData),
                buttons = e.composeButtons,
                keyboardModifiers = PointerKeyboardModifiers(
                    isCtrlPressed = e.ctrlKey,
                    isMetaPressed = e.metaKey,
                    isAltPressed = e.altKey,
                    isShiftPressed = e.shiftKey
                ),
                nativeEvent = e,
                button = e.composeButton
            )
            val result = pointerInputEventProcessor.process(pointerInputEvent, IdentityPositionCalculator)
            Snapshot.sendApplyNotifications()
            if (eventType != PointerEventType.Move || result.anyMovementConsumed || isDown) {
                requestLayoutPass()
            }
        }

        val pDown: (org.w3c.dom.events.Event) -> Unit = { e ->
            val targetEl = e.target as? org.w3c.dom.Element
            if (!domTextInputService.isImeElement(targetEl)) {
                if (targetEl?.closest("span[data-luta-text]") == null && hasStaticDomTextSelection(rootContainer)) {
                    clearStaticDomTextSelection()
                }
                isPointerDown = true
                domTextInputService.setComposePointerSequenceActive(true)
                sendPointer(e as MouseEvent, PointerEventType.Press)
            }
        }
        val pMove: (org.w3c.dom.events.Event) -> Unit = { e ->
            val me = e as? MouseEvent
            if (me != null && (isPointerDown || !domTextInputService.isImeElement(e.target as? org.w3c.dom.Element))) {
                sendPointer(me, PointerEventType.Move)
            }
        }
        val pUp: (org.w3c.dom.events.Event) -> Unit = { e ->
            if (isPointerDown) {
                isPointerDown = false
                lastPointerUpTimestamp = window.performance.now()
                sendPointer(e as MouseEvent, PointerEventType.Release)
                domTextInputService.setComposePointerSequenceActive(false)
                domTextInputService.restoreFocusIfActiveOrPending(false)
            }
        }
        val pCancel: (org.w3c.dom.events.Event) -> Unit = {
            if (isPointerDown) {
                isPointerDown = false
                domTextInputService.setComposePointerSequenceActive(false)
                domTextInputService.restoreFocusIfActiveOrPending(false)
            }
        }
        val onMouseDown: (org.w3c.dom.events.Event) -> Unit = { e ->
            if (domTextInputService.hasActiveElement()) {
                val targetEl = e.target as? org.w3c.dom.Element
                val activeRootEl = activeEditableRootNode?.let { nodeDomMap[it] }
                val isInsideActiveTextbox = activeRootEl != null && targetEl != null && activeRootEl.contains(targetEl)
                val clickableInside = targetEl?.closest("button, [data-luta-clickable='true']")
                val isSeparateClickable = clickableInside != null &&
                    clickableInside !== activeRootEl &&
                    (activeRootEl == null || activeRootEl.contains(clickableInside))
                if (
                    !domTextInputService.isImeElement(targetEl) &&
                    isInsideActiveTextbox &&
                    !isSeparateClickable
                ) {
                    e.preventDefault()
                }
            }
        }
        val pWheel: (org.w3c.dom.events.Event) -> Unit = { e ->
            val me = e as? MouseEvent
            if (me != null) {
                val rect = rootContainer.getBoundingClientRect()
                val x = (me.clientX - rect.left).toFloat()
                val y = (me.clientY - rect.top).toFloat()
                val rawDx = readWheelDeltaX(e).toFloat()
                val rawDy = readWheelDeltaY(e).toFloat()
                val isShifting = me.shiftKey
                val dx = if (isShifting && rawDx == 0f) rawDy else rawDx
                val dy = if (isShifting && rawDx == 0f) 0f else rawDy
                val pointerData = PointerInputEventData(
                    id = PointerId(0),
                    uptime = window.performance.now().toLong(),
                    positionOnScreen = Offset(x, y),
                    position = Offset(x, y),
                    down = isPointerDown,
                    pressure = 0f,
                    type = PointerType.Mouse,
                    scrollDelta = Offset(dx, dy),
                    panGestureOffset = Offset.Zero,
                    scaleGestureFactor = 1f,
                )
                val pointerInputEvent = PointerInputEvent(
                    eventType = PointerEventType.Scroll,
                    uptime = window.performance.now().toLong(),
                    pointers = listOf(pointerData),
                    buttons = me.composeButtons,
                    keyboardModifiers = PointerKeyboardModifiers(
                        isCtrlPressed = me.ctrlKey,
                        isMetaPressed = me.metaKey,
                        isAltPressed = me.altKey,
                        isShiftPressed = me.shiftKey
                    ),
                    nativeEvent = e,
                    button = null
                )
                val result = pointerInputEventProcessor.process(pointerInputEvent, IdentityPositionCalculator)
                if (result.anyMovementConsumed || result.anyChangeConsumed) {
                    e.preventDefault()
                }
                Snapshot.sendApplyNotifications()
                requestLayoutPass()
            }
        }

        onPointerDownListener = pDown
        onMouseDownListener = onMouseDown
        onPointerMoveListener = pMove
        onPointerUpListener = pUp
        onPointerCancelListener = pCancel
        onWheelListener = pWheel

        rootContainer.addEventListener("pointerdown", pDown)
        rootContainer.addEventListener("mousedown", onMouseDown)
        window.addEventListener("pointermove", pMove)
        window.addEventListener("pointerup", pUp)
        window.addEventListener("pointercancel", pCancel)
        addNonPassiveWheelListener(rootContainer, pWheel)
    }

    fun setContent(content: @Composable () -> Unit) {
        GlobalSnapshotManager.ensureStarted()
        rootContentState.value = content
        isContentMounted = true
        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                recomposer.runRecomposeAndApplyChanges()
            } catch (t: Throwable) {
                val fallback = onHmrRecompositionFailure
                if (isHmrUpdateActive && !hasRecoveredCurrentHmrSwap && fallback != null) {
                    hasRecoveredCurrentHmrSwap = true
                    isHmrUpdateActive = false
                    fallback()
                } else {
                    throw t
                }
            }
        }
        composition.setContent {
            ProvideCommonCompositionLocals(
                owner = this,
                content = {
                    val currentContent = rootContentState.value
                    val currentGeneration = hmrGeneration.intValue
                    CompositionLocalProvider(
                        androidx.compose.ui.window.LocalActiveClipEventsTarget provides { rootContainer },
                        androidx.compose.ui.window.LocalDomRootContainer provides rootContainer,
                        LocalPlatformWindowInsets provides (insetsManager?.windowInsets ?: EmptyPlatformWindowInsets),
                        LocalSystemTheme provides systemThemeState.value,
                        LocalSaveableStateRegistry provides saveableStateRegistry,
                        androidx.lifecycle.compose.LocalLifecycleOwner provides domArchitectureComponentsOwner,
                        LocalSavedStateRegistryOwner provides domArchitectureComponentsOwner,
                        LocalHostDefaultProvider provides domHostDefaultProvider,
                        LocalInternalViewModelStoreOwner provides domArchitectureComponentsOwner,
                        LocalInternalNavigationEventDispatcherOwner provides domArchitectureComponentsOwner,
                        LocalLutaHmrGeneration provides currentGeneration,
                        content = currentContent
                    )
                    SideEffect {
                        isHmrUpdateActive = false
                    }
                }
            )
        }
        requestLayoutPass()
    }

    /**
     * Tier-1 in-place HMR update: atomically swaps the root composable lambda and increments
     * [LocalLutaHmrGeneration] (a `staticCompositionLocalOf`). Changing a static CompositionLocal
     * sets `composer.providersInvalid = true` across the subtree and child subcompositions so every
     * composable—including zero-arg stateless wrappers whose `RecomposeScopeImpl` has no anchor—
     * re-executes top-down with the freshly imported module while preserving all `remember` and
     * `rememberSaveable` slots in place.
     */
    fun updateContent(content: @Composable () -> Unit) {
        if (!isContentMounted || isDisposed) {
            setContent(content)
            return
        }
        isHmrUpdateActive = true
        hasRecoveredCurrentHmrSwap = false
        Snapshot.withMutableSnapshot {
            rootContentState.value = content
            hmrGeneration.intValue += 1
        }
        Snapshot.sendApplyNotifications()
        requestLayoutPass()
    }

    fun saveState(): Map<String, List<Any?>> = saveableStateRegistry.performSave()

    fun requestLayoutPass() {
        if (isLayoutPassScheduled) return
        isLayoutPassScheduled = true
        window.requestAnimationFrame {
            isLayoutPassScheduled = false
            measureAndLayout(sendPointerUpdate = true)
        }
    }

    override fun measureAndLayout(sendPointerUpdate: Boolean) {
        val rootNode = root
        if (!rootNode.isAttached) return
        drainEndApplyChangesListeners()

        val (w, h) = syncWindowInfoSize()

        if (w > 0 && h > 0) {
            val constraints = if (isPopup) {
                Constraints(minWidth = 0, maxWidth = w, minHeight = 0, maxHeight = h)
            } else {
                Constraints.fixed(w, h)
            }
            measureAndLayoutDelegate.updateRootConstraints(constraints)
        }
        measureAndLayoutDelegate.measureAndLayout()
        measureAndLayoutDelegate.dispatchOnPositionedCallbacks()
        val imeFocusedBeforeSync = domTextInputService.isImeElement(document.activeElement)
        isSyncingDom = true
        domTextInputService.setDomSyncing(true)
        try {
            refreshActiveEditableTarget(activeInputMethodRequest)
            syncNodeTreeToDom(rootNode)
            domTextInputService.restoreFocusIfActiveOrPending(imeFocusedBeforeSync)
        } finally {
            domTextInputService.setDomSyncing(false)
            isSyncingDom = false
        }

        if (isPopup) {
            onPopupLayoutChange?.invoke(rootNode.width, rootNode.height)
        }
    }

    override fun measureAndLayout(layoutNode: LayoutNode, constraints: Constraints) {
        measureAndLayoutDelegate.measureAndLayout(layoutNode, constraints)
        measureAndLayoutDelegate.dispatchOnPositionedCallbacks()
        val imeFocusedBeforeSync = domTextInputService.isImeElement(document.activeElement)
        isSyncingDom = true
        domTextInputService.setDomSyncing(true)
        try {
            refreshActiveEditableTarget(activeInputMethodRequest)
            val rootFlow = if (layoutNode === root) null else nodeStateMap[layoutNode]?.lastFlowStyle
            syncNodeTreeToDom(layoutNode, flowStyle = rootFlow)
            domTextInputService.restoreFocusIfActiveOrPending(imeFocusedBeforeSync)
        } finally {
            domTextInputService.setDomSyncing(false)
            isSyncingDom = false
        }
    }

    override fun forceMeasureTheSubtree(layoutNode: LayoutNode, affectsLookahead: Boolean) {
        measureAndLayoutDelegate.forceMeasureTheSubtree(layoutNode, affectsLookahead)
    }

    private fun syncNodeTreeToDom(
        node: LayoutNode,
        ancestorLayerInvalidated: Boolean = false,
        insideActiveEditable: Boolean = false,
        flowStyle: ChildFlowStyle? = null,
    ): Boolean {
        val state = nodeStateMap.getOrPut(node) { NodeDomState() }
        if (!node.isAttached || !node.isPlaced) {
            if (!state.lastHidden) {
                nodeDomMap[node]?.style?.display = "none"
                shadowDomMap[node]?.style?.display = "none"
                state.lastHidden = true
            }
            return false
        }

        val modifierChanged = node.modifier !== state.lastModifier
        val needsSemanticsSync = !state.initialized || modifierChanged || state.lastSemanticsGen != semanticsGeneration
        if (modifierChanged) {
            state.lastModifier = node.modifier
            state.drawDirty = true
        }

        var element = nodeDomMap[node]
        if (element == null || needsSemanticsSync) {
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
            val isClickable = isCheckbox || isRadioButton || isSwitch || isTab || mergedConfig?.contains(SemanticsActions.OnClick) == true || config?.contains(SemanticsActions.OnClick) == true
            val isInput = config?.contains(SemanticsProperties.EditableText) == true ||
                config?.contains(SemanticsActions.SetText) == true
            val isDisabled = mergedConfig?.contains(SemanticsProperties.Disabled) == true ||
                config?.contains(SemanticsProperties.Disabled) == true

            state.isButton = isButton
            state.isCheckbox = isCheckbox
            state.isRadioButton = isRadioButton
            state.isSwitch = isSwitch
            state.lastSemanticsGen = semanticsGeneration

            if (element == null) {
                val tagName = if (isButton) "button" else "div"
                val el = document.createElement(tagName) as HTMLElement
                el.setAttribute("data-luta-node", node.semanticsId.toString())
                el.style.position = "absolute"
                el.style.left = "0px"
                el.style.top = "0px"
                el.style.boxSizing = "border-box"
                el.style.padding = "0px"
                if (isInput) {
                    el.setAttribute("role", "textbox")
                    el.style.cursor = if (isDisabled) "default" else "text"
                    el.style.setProperty("pointer-events", "auto")
                } else if (isButton) {
                    el.setAttribute("type", "button")
                    el.style.border = "none"
                    el.style.outline = "none"
                    el.style.background = "transparent"
                    el.style.padding = "0px"
                    el.style.cursor = if (isDisabled) "default" else "pointer"
                    el.style.setProperty("pointer-events", "auto")
                    DomPointerBridge.bindNodeClick(el) {
                        if (window.performance.now() - lastPointerUpTimestamp < 250.0) {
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
                        requestLayoutPass()
                    }
                } else if (isSlider) {
                    el.setAttribute("role", "slider")
                    el.style.cursor = if (isDisabled) "default" else "pointer"
                    el.style.setProperty("pointer-events", "auto")
                } else if (isClickable) {
                    el.style.cursor = if (isDisabled) "default" else "pointer"
                    el.style.setProperty("pointer-events", "auto")
                    if (isCheckbox) {
                        el.setAttribute("role", "checkbox")
                    } else if (isRadioButton) {
                        el.setAttribute("role", "radio")
                    } else if (isSwitch) {
                        el.setAttribute("role", "switch")
                    } else if (isTab) {
                        el.setAttribute("role", "tab")
                    }
                    DomPointerBridge.bindNodeClick(el) {
                        if (window.performance.now() - lastPointerUpTimestamp < 250.0) {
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
                        requestLayoutPass()
                    }
                } else {
                    el.style.setProperty("pointer-events", "none")
                }
                nodeDomMap[node] = el
                element = el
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

            // Full W3C ARIA semantics projection from Compose SemanticsConfiguration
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
                    toggleState == androidx.compose.ui.state.ToggleableState.On
                } else {
                    isSelected == true
                }
                element.setAttribute("aria-checked", isChecked.toString())
                element.setAttribute("data-luta-checked", isChecked.toString())
                element.style.border = "none"
                element.style.outline = "none"
                element.style.background = "transparent"
            } else if (isRadioButton) {
                element.setAttribute("role", "radio")
                val selected = mergedConfig?.getOrNull(SemanticsProperties.Selected)
                    ?: config?.getOrNull(SemanticsProperties.Selected) ?: false
                element.setAttribute("aria-checked", selected.toString())
                element.setAttribute("data-luta-checked", selected.toString())
                element.style.border = "none"
                element.style.outline = "none"
                element.style.background = "transparent"
            } else if (isSwitch) {
                element.setAttribute("role", "switch")
                val toggleState = mergedConfig?.getOrNull(SemanticsProperties.ToggleableState)
                    ?: config?.getOrNull(SemanticsProperties.ToggleableState)
                val isChecked = toggleState == androidx.compose.ui.state.ToggleableState.On
                element.setAttribute("aria-checked", isChecked.toString())
                element.setAttribute("data-luta-checked", isChecked.toString())
                element.style.border = "none"
                element.style.outline = "none"
                element.style.background = "transparent"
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
                if (rangeInfo != null && rangeInfo != androidx.compose.ui.semantics.ProgressBarRangeInfo.Indeterminate) {
                    element.setAttribute("aria-valuemin", rangeInfo.range.start.toString())
                    element.setAttribute("aria-valuemax", rangeInfo.range.endInclusive.toString())
                    element.setAttribute("aria-valuenow", rangeInfo.current.toString())
                }
            } else if (mergedConfig?.contains(SemanticsProperties.ProgressBarRangeInfo) == true || config?.contains(SemanticsProperties.ProgressBarRangeInfo) == true) {
                element.setAttribute("role", "progressbar")
                val rangeInfo = mergedConfig?.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
                    ?: config?.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
                if (rangeInfo != null && rangeInfo != androidx.compose.ui.semantics.ProgressBarRangeInfo.Indeterminate) {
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
        }

        val hostEl = element!!

        // Hierarchical scene-graph mounting: mount to parent LayoutNode DOM element
        var p = node.parent
        var parentEl: HTMLElement? = null
        while (p != null) {
            val candidate = nodeDomMap[p]
            if (candidate != null && candidate != rootContainer) {
                parentEl = candidate
                break
            }
            p = p.parent
        }
        val targetContainer = parentEl ?: rootContainer
        val reparented = hostEl.parentElement != targetContainer
        if (reparented) {
            targetContainer.appendChild(hostEl)
        }
        val becameVisible = state.lastHidden
        if (becameVisible) {
            hostEl.style.display = ""
            shadowDomMap[node]?.style?.display = ""
            state.lastHidden = false
            state.lastLayoutPlan = null
        }

        val localOffset = if (targetContainer === rootContainer || p == null) {
            val pos = node.outerCoordinator.positionInRoot()
            IntOffset(pos.x.toInt(), pos.y.toInt())
        } else {
            computeLayoutOffsetRelativeToParentOuter(node)
        }

        val nodeW = node.width
        val nodeH = node.height
        val offsetChanged = localOffset.x != state.lastLocalX || localOffset.y != state.lastLocalY
        val sizeChanged = nodeW != state.lastWidth || nodeH != state.lastHeight
        val usesFlow = flowStyle != null && flowStyle.useFlowPosition

        val ownLayerInvalidated = state.layerInvalidated
        val inheritedDrawDirty = ancestorLayerInvalidated && !state.hasOwnLayer
        val needsDraw = !state.initialized || state.drawDirty || ownLayerInvalidated || inheritedDrawDirty ||
            sizeChanged || becameVisible || reparented ||
            (offsetChanged && state.hasLayerTransform)

        if (usesFlow) {
            val activeFlow = flowStyle!!
            if (activeFlow != state.lastFlowStyle || !state.initialized || becameVisible) {
                hostEl.style.position = "relative"
                hostEl.style.left = ""
                hostEl.style.top = ""
                hostEl.style.transform = ""
                hostEl.style.setProperty("flex-shrink", "0")
                hostEl.style.setProperty("margin-left", if (activeFlow.marginLeftPx > 0) "${activeFlow.marginLeftPx}px" else "")
                hostEl.style.setProperty("margin-top", if (activeFlow.marginTopPx > 0) "${activeFlow.marginTopPx}px" else "")
                hostEl.style.setProperty("align-self", activeFlow.alignSelf)
                hostEl.style.setProperty("justify-self", activeFlow.justifySelf)
                hostEl.style.setProperty("grid-area", activeFlow.gridArea)
                state.lastFlowStyle = activeFlow
            }
            if (offsetChanged) {
                state.lastLocalX = localOffset.x
                state.lastLocalY = localOffset.y
                if (!needsDraw) {
                    shadowDomMap[node]?.let { shadowDiv ->
                        val sx = localOffset.x.toFloat() + state.shadowOffsetX
                        val sy = localOffset.y.toFloat() + state.shadowOffsetY
                        shadowDiv.style.transform = "translate3d(${sx}px, ${sy}px, 0px)"
                    }
                }
            }
        } else {
            val leftFlowMode = state.lastFlowStyle?.useFlowPosition == true
            if (leftFlowMode) {
                hostEl.style.position = "absolute"
                hostEl.style.left = "0px"
                hostEl.style.top = "0px"
                hostEl.style.removeProperty("flex-shrink")
                hostEl.style.removeProperty("margin-left")
                hostEl.style.removeProperty("margin-top")
                hostEl.style.removeProperty("align-self")
                hostEl.style.removeProperty("justify-self")
                hostEl.style.removeProperty("grid-area")
                state.lastFlowStyle = null
            }
            if (leftFlowMode || offsetChanged || needsDraw) {
                hostEl.style.transform = "translate3d(${localOffset.x}px, ${localOffset.y}px, 0px)"
                state.lastLocalX = localOffset.x
                state.lastLocalY = localOffset.y
                if (offsetChanged && !needsDraw) {
                    shadowDomMap[node]?.let { shadowDiv ->
                        val sx = localOffset.x.toFloat() + state.shadowOffsetX
                        val sy = localOffset.y.toFloat() + state.shadowOffsetY
                        shadowDiv.style.transform = "translate3d(${sx}px, ${sy}px, 0px)"
                    }
                }
            }
        }
        if (sizeChanged || !state.initialized) {
            hostEl.style.width = "${nodeW}px"
            hostEl.style.height = "${nodeH}px"
            state.lastWidth = nodeW
            state.lastHeight = nodeH
        }

        // Mount native WebElementView interop host directly inside its LayoutNode DOM element
        val interopHolder = node.interopViewFactoryHolder as? DomWebInteropViewHolder<*>
        if (interopHolder != null) {
            if (interopHolder.wrapperElement.parentElement !== hostEl) {
                hostEl.appendChild(interopHolder.wrapperElement)
            }
            hostEl.style.setProperty("pointer-events", "auto")
        }

        val isEditableSubtreeRoot = node === activeInnerEditableNode &&
            activeInputMethodRequest != null &&
            domTextInputService.hasActiveElement()
        val isPlainTextNode = node.semanticsConfiguration?.contains(SemanticsProperties.Text) == true
        val isInEditableSubtree = !isPlainTextNode && (insideActiveEditable || isEditableSubtreeRoot)
        var redrewSelf = false
        var xorCirclesForNode: List<androidx.compose.ui.graphics.XorDstOverCircle>? = null

        if (needsDraw) {
            redrewSelf = true
            hostEl.style.setProperty("transform-origin", "")

            // Clear previous frame decorations via a single direct-child pass
            var textSpanToCheck: HTMLElement? = null
            var childScan = hostEl.firstElementChild
            while (childScan != null) {
                val next = childScan.nextElementSibling
                val tag = childScan.tagName.lowercase()
                when {
                    childScan.hasAttribute("data-luta-form") -> Unit
                    tag == "svg" && childScan.hasAttribute("data-luta-svg") -> {
                        childScan.innerHTML = ""
                    }
                    tag == "span" && childScan.hasAttribute("data-luta-text") -> {
                        (childScan as? HTMLElement)?.let {
                            it.setAttribute("data-luta-text-stale", "true")
                            textSpanToCheck = it
                        }
                    }
                    childScan.hasAttribute("data-luta-gradient") ||
                        childScan.hasAttribute("data-luta-img") ||
                        childScan.hasAttribute("data-luta-shadow") -> {
                        hostEl.removeChild(childScan)
                    }
                }
                childScan = next
            }

            // Execute drawing operations into the node's element
            currentDrawingElement = hostEl
            currentDrawingNode = node
            currentDrawingTargetContainer = targetContainer
            currentDrawingLocalOffset = localOffset
            currentDrawingUsedDecoupledShadow = false
            currentDrawingNodeHasShadow = false
            currentDrawingHasOuterClip = false
            currentDrawingHasLayerTransform = false
            currentDrawingUsesFlowPosition = usesFlow
            currentDrawingAccumAlpha = 1f
            hostEl.style.boxShadow = ""
            hostEl.style.border = if (state.isButton) "none" else ""
            hostEl.style.borderRadius = ""
            hostEl.style.setProperty("overflow", "visible")
            hostEl.style.setProperty("clip-path", "")
            hostEl.style.setProperty("filter", "")
            hostEl.style.opacity = "1"
            hostEl.style.background = ""
            hostEl.removeAttribute("data-luta-gradient")
            hostEl.style.backgroundColor = if (state.isButton) "transparent" else ""

            val domCanvas = DomCanvas(hostEl)
            try {
                domCanvas.suppressEditableText = isInEditableSubtree
                domCanvas.suppressEditableShapes = isInEditableSubtree && node !== activeEditableRootNode
                val outerPos = node.outerCoordinator.position
                domCanvas.translate(-outerPos.x.toFloat(), -outerPos.y.toFloat())
                snapshotObserver.observeReads(node, onCommitAffectingDraw) {
                    node.draw(domCanvas, null)
                }
                if (domCanvas.xorDstOverCircles.isNotEmpty()) {
                    xorCirclesForNode = domCanvas.xorDstOverCircles.toList()
                }
                if (isInEditableSubtree && domCanvas.capturedEditableTextStyle != null) {
                    activeCapturedEditableTextStyle = domCanvas.capturedEditableTextStyle
                }
            } catch (t: Throwable) {
                // Draw will catch up once layout pass finalizes
            } finally {
                state.lastBorderWidthPx = domCanvas.appliedBorderWidthPx
                currentDrawingUsesFlowPosition = false
                if (!currentDrawingUsedDecoupledShadow) {
                    shadowDomMap.remove(node)?.remove()
                }
                // Remove text span if this node did not paint text in this frame
                textSpanToCheck?.let { span ->
                    if (span.getAttribute("data-luta-text-stale") == "true" && span.parentElement === hostEl) {
                        hostEl.removeChild(span)
                    }
                }
                state.hasLayerTransform = currentDrawingHasLayerTransform
                state.lastXorCircles = xorCirclesForNode
                state.drawDirty = false
                state.layerInvalidated = false
                state.initialized = true
                currentDrawingNode = null
                currentDrawingElement = null
                currentDrawingTargetContainer = null
            }

            if (state.isCheckbox || state.isSwitch || state.isRadioButton) {
                hostEl.style.border = "none"
                hostEl.style.outline = "none"
                hostEl.style.background = "transparent"
                hostEl.style.setProperty("overflow", "visible")
            }
        }

        // Recurse children in Compose paint/zIndex order and keep DOM sibling order synchronized
        val childInheritInvalidation = ownLayerInvalidated || inheritedDrawDirty
        var prevNode: org.w3c.dom.Node? = null
        var scan = hostEl.firstChild
        while (scan != null) {
            val isChildNode = (scan as? HTMLElement)?.let {
                it.hasAttribute("data-luta-node") || it.hasAttribute("data-luta-shadow-for")
            } == true
            if (isChildNode) break
            prevNode = scan
            scan = scan.nextSibling
        }
        fun placeAfterCursor(target: HTMLElement) {
            val expectedNext = if (prevNode == null) hostEl.firstChild else prevNode!!.nextSibling
            if (target !== expectedNext) {
                hostEl.insertBefore(target, expectedNext)
            }
            prevNode = target
        }

        var anyDescendantRedrew = false
        val zChildren = node.zSortedChildren
        val placedChildren = ArrayList<LayoutNode>(zChildren.size)
        val childBoxes = ArrayList<ChildBox>(zChildren.size)
        for (i in 0 until zChildren.size) {
            val child = zChildren[i]
            if (child.isAttached && child.isPlaced) {
                placedChildren.add(child)
                val childOffset = computeLayoutOffsetRelativeToParentOuter(child)
                val childHasLayerTransform = nodeStateMap[child]?.hasLayerTransform == true
                childBoxes.add(
                    ChildBox(
                        x = childOffset.x,
                        y = childOffset.y,
                        width = child.width,
                        height = child.height,
                        hasLayerTransform = childHasLayerTransform,
                    )
                )
            }
        }

        val eligibleForFlow = !isEditableSubtreeRoot &&
            interopHolder == null &&
            !state.isCheckbox &&
            !state.isSwitch &&
            !state.isRadioButton &&
            placedChildren.isNotEmpty()
        var layoutPlan = DomLayoutClassifier.classify(
            containerWidth = nodeW,
            containerHeight = nodeH,
            borderWidthPx = state.lastBorderWidthPx,
            children = childBoxes,
            eligibleForFlow = eligibleForFlow,
        )
        applyContainerLayoutPlan(hostEl, state, layoutPlan)

        val placedChildStyleMap = if (placedChildren.isNotEmpty()) {
            HashMap<LayoutNode, ChildFlowStyle>(placedChildren.size).also { map ->
                for (i in placedChildren.indices) {
                    map[placedChildren[i]] = layoutPlan.childStyles[i]
                }
            }
        } else null

        for (i in 0 until zChildren.size) {
            val child = zChildren[i]
            val childFlow = placedChildStyleMap?.get(child)
            if (syncNodeTreeToDom(child, childInheritInvalidation, isInEditableSubtree, childFlow)) {
                anyDescendantRedrew = true
            }
            if (child.isAttached && child.isPlaced) {
                shadowDomMap[child]?.let { shadowEl ->
                    if (shadowEl.parentElement == hostEl) placeAfterCursor(shadowEl)
                }
                nodeDomMap[child]?.let { childEl ->
                    if (childEl.parentElement == hostEl) placeAfterCursor(childEl)
                }
            }
        }

        if (layoutPlan.mode != DomLayoutMode.ABSOLUTE && placedChildren.any { nodeStateMap[it]?.hasLayerTransform == true }) {
            layoutPlan = DomLayoutClassifier.classify(nodeW, nodeH, state.lastBorderWidthPx, childBoxes, false)
            applyContainerLayoutPlan(hostEl, state, layoutPlan)
            for (i in 0 until zChildren.size) {
                val child = zChildren[i]
                if (nodeStateMap[child]?.hasLayerTransform == true) {
                    nodeStateMap[child]?.drawDirty = true
                }
                syncNodeTreeToDom(child, childInheritInvalidation, isInEditableSubtree, null)
            }
        }

        if (isEditableSubtreeRoot) {
            val req = activeInputMethodRequest
            if (req != null) {
                val (autocompleteToken, fieldName) = resolveEditableAutofillMeta(activeEditableRootNode)
                domTextInputService.updateHostAndRect(
                    hostElement = hostEl,
                    fieldRect = resolveEditableRect(req),
                    isPassword = isEditablePassword(req, activeEditableRootNode),
                    textStyle = req.textLayoutResult()?.layoutInput?.style,
                    density = density,
                    capturedStyle = activeCapturedEditableTextStyle,
                    autocompleteToken = autocompleteToken,
                    fieldName = fieldName,
                )
            }
        }

        val activeXorCircles = xorCirclesForNode ?: if (anyDescendantRedrew) state.lastXorCircles else null
        if (activeXorCircles != null) {
            val hostRootPos = node.outerCoordinator.positionInRoot()
            applyXorDstOverRecolor(node, hostRootPos, activeXorCircles)
        }
        return redrewSelf || anyDescendantRedrew
    }

    private fun applyXorDstOverRecolor(
        rootNode: LayoutNode,
        hostRootPos: Offset,
        circles: List<androidx.compose.ui.graphics.XorDstOverCircle>
    ) {
        fun visit(curr: LayoutNode) {
            if (!curr.isAttached || !curr.isPlaced) return
            val el = nodeDomMap[curr]
            if (el != null && curr !== rootNode) {
                val span = el.querySelector(":scope > span[data-luta-text]") as? HTMLElement
                if (span != null) {
                    val p = curr.outerCoordinator.positionInRoot()
                    val cx = p.x + curr.width / 2f - hostRootPos.x
                    val cy = p.y + curr.height / 2f - hostRootPos.y
                    for (c in circles) {
                        val dx = cx - c.cx
                        val dy = cy - c.cy
                        if (dx * dx + dy * dy <= c.radius * c.radius) {
                            span.style.color = c.colorCss
                            break
                        }
                    }
                }
            }
            val children = curr.zSortedChildren
            for (i in 0 until children.size) {
                visit(children[i])
            }
        }
        visit(rootNode)
    }

    override fun onRequestMeasure(
        layoutNode: LayoutNode,
        affectsLookahead: Boolean,
        forceRequest: Boolean,
        scheduleMeasureAndLayout: Boolean
    ) {
        nodeStateMap[layoutNode]?.drawDirty = true
        if (affectsLookahead) {
            if (measureAndLayoutDelegate.requestLookaheadRemeasure(layoutNode, forceRequest) &&
                scheduleMeasureAndLayout
            ) {
                requestLayoutPass()
            }
        } else if (measureAndLayoutDelegate.requestRemeasure(layoutNode, forceRequest) &&
            scheduleMeasureAndLayout
        ) {
            requestLayoutPass()
        }
    }

    override fun onRequestRelayout(
        layoutNode: LayoutNode,
        affectsLookahead: Boolean,
        forceRequest: Boolean
    ) {
        if (affectsLookahead) {
            if (measureAndLayoutDelegate.requestLookaheadRelayout(layoutNode, forceRequest)) {
                requestLayoutPass()
            }
        } else if (measureAndLayoutDelegate.requestRelayout(layoutNode, forceRequest)) {
            requestLayoutPass()
        }
    }

    override fun requestOnPositionedCallback(layoutNode: LayoutNode) {
        measureAndLayoutDelegate.requestOnPositionedCallback(layoutNode)
    }

    override fun onPreAttach(node: LayoutNode) {
        _layoutNodes[node.semanticsId] = node
    }

    override fun onPostAttach(node: LayoutNode) {}

    override fun onDetach(node: LayoutNode) {
        _layoutNodes.remove(node.semanticsId)
        measureAndLayoutDelegate.onNodeDetached(node)
        snapshotObserver.clear(node)
        rectManager.remove(node)
        val el = nodeDomMap.remove(node)
        (node.interopViewFactoryHolder as? DomWebInteropViewHolder<*>)?.wrapperElement?.remove()
        el?.remove()
        if (node === activeEditableRootNode) {
            activeEditableRootNode = null
        }
        if (node === activeInnerEditableNode) {
            activeInnerEditableNode = null
        }
        shadowDomMap.remove(node)?.remove()
        nodeStateMap.remove(node)
    }

    override fun calculatePositionInWindow(localPosition: Offset): Offset =
        Offset(localPosition.x + windowOffset.x, localPosition.y + windowOffset.y)

    override fun calculateLocalPosition(positionInWindow: Offset): Offset =
        Offset(positionInWindow.x - windowOffset.x, positionInWindow.y - windowOffset.y)

    override fun requestAutofill(node: LayoutNode) {}

    override fun createLayer(
        drawBlock: (canvas: Canvas, parentLayer: GraphicsLayer?) -> Unit,
        invalidateParentLayer: () -> Unit,
        explicitLayer: GraphicsLayer?
    ): OwnedLayer {
        val transform = Matrix()
        val inverseTransform = Matrix()
        var ownerNode: LayoutNode? = null
        var currentElevation: Float = explicitLayer?.shadowElevation ?: 0f
        var currentAmbientShadowColor: Color = explicitLayer?.ambientShadowColor ?: Color.Black
        var currentSpotShadowColor: Color = explicitLayer?.spotShadowColor ?: Color.Black
        var currentClip: Boolean = false
        var currentAlpha: Float = 1f
        var currentShape: Shape? = null
        var currentRenderEffect: RenderEffect? = explicitLayer?.renderEffect
        var layerSize: IntSize = IntSize.Zero
        var layerPosition: IntOffset = IntOffset.Zero
        var layerScaleX: Float = 1f
        var layerScaleY: Float = 1f
        var layerRotationZ: Float = 0f
        var layerTranslationX: Float = 0f
        var layerTranslationY: Float = 0f
        var layerPivotX: Float = 0.5f
        var layerPivotY: Float = 0.5f

        fun renderEffectToCssFilter(effect: RenderEffect?): String {
            return effect?.toDomCssFilterString() ?: ""
        }

        // Only mark the layer's own LayoutNode dirty when CSS-inherited layer visual properties
        // (alpha, scale, rotation, translation, clip, shadow, filter) change; HTML DOM children
        // inherit those compositor properties natively without subtree redraw or SVG teardown.
        fun markSelfDrawDirty() {
            ownerNode?.let { node ->
                nodeStateMap[node]?.drawDirty = true
            }
        }

        // Imperative layer invalidation (e.g. a layerless child DrawModifierNode calling
        // invalidateDraw()) only needs to mark this layer's immediate non-layer subtree.
        fun markLayerSubtreeDirty() {
            ownerNode?.let { node ->
                nodeStateMap[node]?.let {
                    it.drawDirty = true
                    it.layerInvalidated = true
                }
            }
        }

        return object : OwnedLayer {
            override fun updateLayerProperties(scope: ReusableGraphicsLayerScope) {
                val nextElevation = if (explicitLayer != null) {
                    explicitLayer.shadowElevation
                } else {
                    scope.shadowElevation
                }
                val nextAmbientColor = explicitLayer?.ambientShadowColor ?: scope.ambientShadowColor
                val nextSpotColor = explicitLayer?.spotShadowColor ?: scope.spotShadowColor
                val nextRenderEffect = explicitLayer?.renderEffect ?: scope.renderEffect

                val changed = layerScaleX != scope.scaleX ||
                    layerScaleY != scope.scaleY ||
                    layerRotationZ != scope.rotationZ ||
                    layerTranslationX != scope.translationX ||
                    layerTranslationY != scope.translationY ||
                    layerPivotX != scope.transformOrigin.pivotFractionX ||
                    layerPivotY != scope.transformOrigin.pivotFractionY ||
                    currentElevation != nextElevation ||
                    currentAmbientShadowColor != nextAmbientColor ||
                    currentSpotShadowColor != nextSpotColor ||
                    currentClip != scope.clip ||
                    currentAlpha != scope.alpha ||
                    currentShape != scope.shape ||
                    currentRenderEffect != nextRenderEffect

                layerScaleX = scope.scaleX
                layerScaleY = scope.scaleY
                layerRotationZ = scope.rotationZ
                layerTranslationX = scope.translationX
                layerTranslationY = scope.translationY
                layerPivotX = scope.transformOrigin.pivotFractionX
                layerPivotY = scope.transformOrigin.pivotFractionY

                transform.reset()
                val px = layerPivotX * layerSize.width
                val py = layerPivotY * layerSize.height
                transform.translate(layerTranslationX, layerTranslationY)
                transform.translate(px, py)
                transform.scale(layerScaleX, layerScaleY)
                transform.rotateZ(layerRotationZ)
                transform.translate(-px, -py)
                if (!transform.invertTo(inverseTransform)) {
                    inverseTransform.reset()
                }

                currentElevation = nextElevation
                currentAmbientShadowColor = nextAmbientColor
                currentSpotShadowColor = nextSpotColor
                currentClip = scope.clip
                currentAlpha = scope.alpha
                currentShape = scope.shape
                currentRenderEffect = nextRenderEffect
                if (changed) {
                    markSelfDrawDirty()
                    if (!isSyncingDom) {
                        requestLayoutPass()
                    }
                }
            }

            override fun isInLayer(position: Offset): Boolean = true

            override fun move(position: IntOffset) {
                if (layerPosition != position) {
                    layerPosition = position
                    markSelfDrawDirty()
                    if (!isSyncingDom) {
                        requestLayoutPass()
                    }
                }
            }

            override fun resize(size: IntSize) {
                if (layerSize != size) {
                    layerSize = size
                    markSelfDrawDirty()
                }
            }

            override fun drawLayer(canvas: Canvas, parentLayer: GraphicsLayer?) {
                val domCanvas = canvas as? DomCanvas
                val host = domCanvas?.hostElement ?: currentDrawingElement
                val drawingNode = currentDrawingNode
                if (drawingNode != null) {
                    ownerNode = drawingNode
                    nodeStateMap[drawingNode]?.hasOwnLayer = true
                }
                val hostW = drawingNode?.width ?: 0
                val hostH = drawingNode?.height ?: 0
                val layerW = layerSize.width
                val layerH = layerSize.height

                val tx = (domCanvas?.translationX ?: 0f) + layerPosition.x.toFloat()
                val ty = (domCanvas?.translationY ?: 0f) + layerPosition.y.toFloat()

                val isDecoupledLayer = tx != 0f || ty != 0f || layerW != hostW || layerH != hostH

                val currentOutline = if (currentShape != null && layerW > 0 && layerH > 0) {
                    currentShape?.createOutline(layerSize.toSize(), layoutDirection, density)
                } else null

                val radiusCss = when (currentOutline) {
                    is Outline.Rounded -> {
                        val rr = currentOutline.roundRect
                        "${rr.topLeftCornerRadius.x}px ${rr.topRightCornerRadius.x}px ${rr.bottomRightCornerRadius.x}px ${rr.bottomLeftCornerRadius.x}px"
                    }
                    else -> "0px"
                }

                if (host != null) {
                    currentDrawingAccumAlpha *= currentAlpha
                    host.style.opacity = currentDrawingAccumAlpha.toString()

                    val cssFilter = renderEffectToCssFilter(currentRenderEffect)
                    if (cssFilter.isNotEmpty()) {
                        val existingFilter = host.style.getPropertyValue("filter")
                        host.style.setProperty(
                            "filter",
                            if (existingFilter.isNotEmpty()) "$existingFilter $cssFilter" else cssFilter
                        )
                    }

                    val hasLayerTransform = layerScaleX != 1f || layerScaleY != 1f ||
                        layerRotationZ != 0f || layerTranslationX != 0f || layerTranslationY != 0f
                    if (hasLayerTransform) {
                        currentDrawingHasLayerTransform = true
                        host.style.setProperty("transform-origin", "${layerPivotX * 100f}% ${layerPivotY * 100f}%")
                        val txCss = if (currentDrawingUsesFlowPosition) {
                            layerTranslationX
                        } else {
                            currentDrawingLocalOffset.x.toFloat() + layerTranslationX
                        }
                        val tyCss = if (currentDrawingUsesFlowPosition) {
                            layerTranslationY
                        } else {
                            currentDrawingLocalOffset.y.toFloat() + layerTranslationY
                        }
                        val sb = StringBuilder("translate3d(${txCss}px, ${tyCss}px, 0px)")
                        if (layerRotationZ != 0f) sb.append(" rotate(${layerRotationZ}deg)")
                        if (layerScaleX != 1f || layerScaleY != 1f) sb.append(" scale($layerScaleX, $layerScaleY)")
                        host.style.transform = sb.toString()
                    }

                    if (currentElevation > 0f) {
                        currentDrawingNodeHasShadow = true
                        val dp = if (density.density > 0f) currentElevation / density.density else currentElevation
                        // Calibrated to Skia ShadowUtils (LegacyRenderNodeLayer.skiko.kt):
                        // light at (0, -300dp, 600dp), ambientAlpha=0.039..0.06, spotAlpha=0.19
                        val zRatio = dp / (600f - dp).coerceAtLeast(100f)
                        val maxSpotX = (dp * 0.35f).coerceAtLeast(0f)
                        val maxSpotY = (dp * 0.75f).coerceAtLeast(0f)
                        val spotX = ((layerW / 2f) * zRatio).coerceIn(0f, maxSpotX)
                        val spotY = (dp * 0.45f + (layerH / 2f) * zRatio * 0.25f).coerceIn(minOf(1f, maxSpotY), maxSpotY)
                        val spotBlur = (dp * 1.35f).coerceAtLeast(2f)
                        val ambientBlur = (dp * 0.75f).coerceAtLeast(1.5f)
                        fun shadowRgba(c: Color, factor: Float): String {
                            val r = (c.red * 255f).toInt().coerceIn(0, 255)
                            val g = (c.green * 255f).toInt().coerceIn(0, 255)
                            val b = (c.blue * 255f).toInt().coerceIn(0, 255)
                            val a = (c.alpha * factor).coerceIn(0f, 1f)
                            return "rgba($r, $g, $b, $a)"
                        }
                        val spotCss = shadowRgba(currentSpotShadowColor, 0.19f)
                        val ambientCss = shadowRgba(currentAmbientShadowColor, 0.06f)
                        val shadowCss = "${spotX}px ${spotY}px ${spotBlur}px $spotCss, 0px 0px ${ambientBlur}px $ambientCss"

                        val targetParent = currentDrawingTargetContainer
                        if (drawingNode != null && targetParent != null) {
                            // Always render elevation shadows on a sibling behind `host` so inner clip-path
                            // or overflow:hidden layers on the same node never slice off outer shadows.
                            currentDrawingUsedDecoupledShadow = true
                            val shadowDiv = shadowDomMap.getOrPut(drawingNode) {
                                (document.createElement("div") as HTMLElement).also {
                                    it.setAttribute("data-luta-shadow-for", drawingNode.semanticsId.toString())
                                    it.style.position = "absolute"
                                    it.style.left = "0px"
                                    it.style.top = "0px"
                                    it.style.setProperty("pointer-events", "none")
                                }
                            }
                            if (shadowDiv.style.display == "none") shadowDiv.style.display = ""
                            val sx = currentDrawingLocalOffset.x.toFloat() + tx + layerTranslationX
                            val sy = currentDrawingLocalOffset.y.toFloat() + ty + layerTranslationY
                            nodeStateMap[drawingNode]?.let { st ->
                                st.shadowOffsetX = tx + layerTranslationX
                                st.shadowOffsetY = ty + layerTranslationY
                            }
                            shadowDiv.style.setProperty("transform-origin", "${layerPivotX * 100f}% ${layerPivotY * 100f}%")
                            val shadowTransform = StringBuilder("translate3d(${sx}px, ${sy}px, 0px)")
                            if (layerRotationZ != 0f) shadowTransform.append(" rotate(${layerRotationZ}deg)")
                            if (layerScaleX != 1f || layerScaleY != 1f) shadowTransform.append(" scale($layerScaleX, $layerScaleY)")
                            shadowDiv.style.transform = shadowTransform.toString()
                            shadowDiv.style.width = "${layerW}px"
                            shadowDiv.style.height = "${layerH}px"
                            shadowDiv.style.borderRadius = radiusCss
                            shadowDiv.style.boxShadow = shadowCss
                            shadowDiv.style.opacity = currentDrawingAccumAlpha.toString()
                            if (shadowDiv.parentElement != targetParent || shadowDiv.nextSibling !== host) {
                                targetParent.insertBefore(shadowDiv, host)
                            }
                            host.style.boxShadow = ""
                        } else {
                            host.style.boxShadow = shadowCss
                            host.style.borderRadius = radiusCss
                        }
                    }
                }

                canvas.save()
                canvas.translate(layerPosition.x.toFloat(), layerPosition.y.toFloat())

                if (currentClip) {
                    domCanvas?.pushLayerClipOutline(currentOutline, layerSize)
                    if (host != null) {
                        if (!isDecoupledLayer) {
                            val preserveOuterRadius = currentDrawingHasOuterClip && currentOutline !is Outline.Rounded
                            currentDrawingHasOuterClip = true
                            host.style.setProperty("overflow", "clip")
                            if (!preserveOuterRadius) {
                                host.style.borderRadius = radiusCss
                            }
                            host.style.setProperty("clip-path", "")
                        } else if (!currentDrawingHasOuterClip) {
                            val top = ty
                            val left = tx
                            val right = hostW - (tx + layerW)
                            val bottom = hostH - (ty + layerH)
                            host.style.setProperty("overflow", "visible")
                            host.style.setProperty("clip-path", "inset(${top}px ${right}px ${bottom}px ${left}px round ${radiusCss})")
                        }
                    }
                }

                drawBlock(canvas, parentLayer)
                canvas.restore()
            }

            override fun updateDisplayList() {}
            override fun invalidate() {
                markLayerSubtreeDirty()
                if (!isSyncingDom) {
                    requestLayoutPass()
                }
            }
            override fun destroy() {}

            override fun mapOffset(point: Offset, inverse: Boolean): Offset {
                return if (inverse) inverseTransform.map(point) else transform.map(point)
            }

            override fun mapBounds(rect: MutableRect, inverse: Boolean) {
                if (inverse) inverseTransform.map(rect) else transform.map(rect)
            }

            override fun reuseLayer(drawBlock: (Canvas, GraphicsLayer?) -> Unit, invalidateParentLayer: () -> Unit) {}

            override fun transform(matrix: Matrix) {
                matrix.timesAssign(transform)
            }

            override val underlyingMatrix: Matrix get() = transform
            override var frameRate: Float = 0f
            override var isFrameRateFromParent: Boolean = false

            override fun inverseTransform(matrix: Matrix) {
                matrix.timesAssign(inverseTransform)
            }
        }
    }

    override fun onSemanticsChange() {
        semanticsGeneration++
    }
    override fun onLayoutChange(layoutNode: LayoutNode) {
        requestLayoutPass()
    }
    override fun onLayoutNodeDeactivated(layoutNode: LayoutNode) {
        nodeStateMap[layoutNode]?.drawDirty = true
    }
    override fun onInteropViewLayoutChange(view: InteropView) {}

    override fun registerOnEndApplyChangesListener(listener: () -> Unit) {
        if (listener !in endApplyChangesListeners) {
            endApplyChangesListeners.add(listener)
        }
        requestLayoutPass()
    }

    private fun drainEndApplyChangesListeners() {
        while (endApplyChangesListeners.isNotEmpty()) {
            val listeners = endApplyChangesListeners.toList()
            endApplyChangesListeners.clear()
            listeners.forEach { it() }
        }
    }

    override fun onEndApplyChanges() {
        drainEndApplyChangesListeners()
        requestLayoutPass()
    }

    override fun registerOnLayoutCompletedListener(listener: Owner.OnLayoutCompletedListener) {
        measureAndLayoutDelegate.registerOnLayoutCompletedListener(listener)
    }

    private fun Rect?.takeIfValid(): Rect? =
        if (this != null && width > 0f && height > 0f) this else null

    private fun resolveEditableRect(request: PlatformTextInputMethodRequest): Rect? =
        request.textClippingRectInRoot().takeIfValid()
            ?: request.textFieldRectInRoot().takeIfValid()
            ?: request.focusedRectInRoot().takeIfValid()

    private fun LayoutNode.hasPlainTextSemanticsOrDescendant(): Boolean {
        if (!isAttached || !isPlaced) return false
        if (semanticsConfiguration?.contains(SemanticsProperties.Text) == true) return true
        val children = zSortedChildren
        for (i in 0 until children.size) {
            if (children[i].hasPlainTextSemanticsOrDescendant()) return true
        }
        return false
    }

    private fun resolveEditableAutofillMeta(rootNode: LayoutNode?): Pair<String?, String?> {
        if (rootNode == null) return null to null
        val config = rootNode.semanticsConfiguration
        val mergedConfig = if (rootNode.nodes.has(Nodes.Semantics)) {
            SemanticsNode(rootNode, mergingEnabled = true).config
        } else config
        val contentType = config?.getOrNull(SemanticsProperties.ContentType)
            ?: mergedConfig?.getOrNull(SemanticsProperties.ContentType)
        val testTag = config?.getOrNull(SemanticsProperties.TestTag)
            ?: mergedConfig?.getOrNull(SemanticsProperties.TestTag)
        return contentType?.toHtmlAutocompleteToken() to testTag
    }

    private fun isEditablePassword(
        request: PlatformTextInputMethodRequest,
        rootNode: LayoutNode?,
    ): Boolean {
        val kt = request.imeOptions.keyboardType
        if (kt == KeyboardType.Password || kt == KeyboardType.NumberPassword) return true
        return rootNode?.semanticsConfiguration?.contains(SemanticsProperties.Password) == true
    }

    private fun markSubtreeDrawDirty(node: LayoutNode?) {
        if (node == null) return
        nodeStateMap[node]?.drawDirty = true
        val children = node.children
        for (i in 0 until children.size) {
            markSubtreeDrawDirty(children[i])
        }
    }

    private fun setActiveEditableNodes(nextRoot: LayoutNode?, nextInner: LayoutNode?) {
        val prevInner = activeInnerEditableNode
        if (prevInner !== nextInner) {
            markSubtreeDrawDirty(prevInner)
            markSubtreeDrawDirty(nextInner)
            activeCapturedEditableTextStyle = null
            if (!isSyncingDom) {
                requestLayoutPass()
            }
        }
        activeEditableRootNode = nextRoot
        activeInnerEditableNode = nextInner
    }

    private fun refreshActiveEditableTarget(request: PlatformTextInputMethodRequest?): LayoutNode? {
        if (request == null) {
            setActiveEditableNodes(null, null)
            return null
        }
        val focusNode = focusOwner.activeFocusTargetNode
        val focusedRoot = if (focusNode != null && focusNode.node.isAttached) {
            focusNode.requireLayoutNode()
        } else null

        if (focusedRoot == null || !focusedRoot.isAttached || !focusedRoot.isPlaced) {
            setActiveEditableNodes(null, null)
            return null
        }

        val clipRect = resolveEditableRect(request)
        var bestNode: LayoutNode? = null
        var bestHasDraw = false
        var bestScore = Float.MAX_VALUE
        if (clipRect != null) {
            fun walk(candidate: LayoutNode) {
                if (!candidate.isAttached || !candidate.isPlaced) return
                if (!candidate.hasPlainTextSemanticsOrDescendant()) {
                    val pos = candidate.outerCoordinator.positionInRoot()
                    val diff = abs(pos.x - clipRect.left) +
                        abs(pos.y - clipRect.top) +
                        abs(candidate.width.toFloat() - clipRect.width) +
                        abs(candidate.height.toFloat() - clipRect.height)
                    if (diff <= 8f) {
                        val candidateHasDraw = candidate !== focusedRoot && candidate.nodes.has(Nodes.Draw)
                        // Pinpoint the outermost non-root Draw node matching clipRect (e.g.
                        // CoreTextField SimpleLayout or BasicTextField TextFieldCoreModifier) so
                        // sibling placeholder mount/unmount never shifts the host node mid-typing.
                        val beatsCurrent = when {
                            bestNode == null -> true
                            candidateHasDraw && !bestHasDraw -> true
                            !candidateHasDraw && bestHasDraw -> false
                            bestNode === focusedRoot && candidate !== focusedRoot && diff <= bestScore + 0.5f -> true
                            else -> diff < bestScore - 0.5f
                        }
                        if (beatsCurrent) {
                            bestScore = diff
                            bestNode = candidate
                            bestHasDraw = candidateHasDraw
                        }
                    }
                }
                val children = candidate.zSortedChildren
                for (i in 0 until children.size) {
                    walk(children[i])
                }
            }
            walk(focusedRoot)
        }
        val resolvedInner = bestNode ?: if (!focusedRoot.hasPlainTextSemanticsOrDescendant()) focusedRoot else null
        setActiveEditableNodes(focusedRoot, resolvedInner)
        return resolvedInner
    }

    private val textInputSessionMutex = SessionMutex<TextInputSession>()
    internal var activeInputMethodRequest: PlatformTextInputMethodRequest? = null

    private inner class TextInputSession(
        coroutineScope: CoroutineScope,
    ) : PlatformTextInputSessionScope, CoroutineScope by coroutineScope {
        private val innerSessionMutex = SessionMutex<Nothing?>()

        override suspend fun startInputMethod(request: PlatformTextInputMethodRequest): Nothing {
            innerSessionMutex.withSessionCancellingPrevious<Nothing>(
                sessionInitializer = { null }
            ) {
                try {
                    activeInputMethodRequest = request
                    val innerNode = refreshActiveEditableTarget(request)
                    val initialHost = innerNode?.let { nodeDomMap[it] }
                    val initialRect = resolveEditableRect(request)
                    val (initialAutocomplete, initialFieldName) = resolveEditableAutofillMeta(activeEditableRootNode)
                    domTextInputService.startExternalSession(
                        value = request.value(),
                        imeOptions = request.imeOptions,
                        isPassword = isEditablePassword(request, activeEditableRootNode),
                        hostElement = initialHost,
                        fieldRect = initialRect,
                        textStyle = request.textLayoutResult()?.layoutInput?.style,
                        density = density,
                        autocompleteToken = initialAutocomplete,
                        fieldName = initialFieldName,
                        onEditCommand = request.onEditCommand,
                        onImeAction = request.onImeAction,
                    )
                    coroutineScope {
                        launch {
                            snapshotFlow { request.value() }.collect { newValue ->
                                domTextInputService.updateState(null, newValue)
                            }
                        }
                        launch {
                            snapshotFlow {
                                Triple(
                                    request.textClippingRectInRoot(),
                                    request.textFieldRectInRoot(),
                                    request.focusedRectInRoot(),
                                )
                            }.collect {
                                val updatedInner = refreshActiveEditableTarget(request)
                                val updatedHost = updatedInner?.let { nodeDomMap[it] }
                                val (updatedAutocomplete, updatedFieldName) = resolveEditableAutofillMeta(activeEditableRootNode)
                                domTextInputService.updateHostAndRect(
                                    hostElement = updatedHost,
                                    fieldRect = resolveEditableRect(request),
                                    isPassword = isEditablePassword(request, activeEditableRootNode),
                                    textStyle = request.textLayoutResult()?.layoutInput?.style,
                                    density = density,
                                    autocompleteToken = updatedAutocomplete,
                                    fieldName = updatedFieldName,
                                )
                            }
                        }
                        awaitCancellation()
                    }
                } finally {
                    if (activeInputMethodRequest === request) {
                        activeInputMethodRequest = null
                        domTextInputService.clearExternalSession()
                        setActiveEditableNodes(null, null)
                    }
                }
            }
        }
    }

    override suspend fun textInputSession(
        session: suspend PlatformTextInputSessionScope.() -> Nothing
    ): Nothing {
        textInputSessionMutex.withSessionCancellingPrevious<Nothing>(
            sessionInitializer = ::TextInputSession,
            session = session
        )
    }

    override fun screenToLocal(positionOnScreen: Offset): Offset =
        Offset(positionOnScreen.x - windowOffset.x, positionOnScreen.y - windowOffset.y)

    override fun localToScreen(localPosition: Offset): Offset =
        Offset(localPosition.x + windowOffset.x, localPosition.y + windowOffset.y)

    fun dispose() {
        if (isDisposed) return
        isDisposed = true
        onHmrRecompositionFailure = null
        domArchitectureComponentsOwner.registry.currentState = Lifecycle.State.DESTROYED
        domArchitectureComponentsOwner.navigationEventDispatcher.dispose()
        domArchitectureComponentsOwner.viewModelStore.clear()
        unregisterFontLoadedListener?.invoke()
        unregisterFontLoadedListener = null
        insetsManager?.dispose()
        domTextInputService.dispose()
        snapshotObserver.stopObserving()
        composition.dispose()
        recomposer.cancel()
        coroutineJob.cancel()
        onResizeListener?.let { window.removeEventListener("resize", it) }
        onWindowFocusListener?.let { window.removeEventListener("focus", it) }
        onWindowBlurListener?.let { window.removeEventListener("blur", it) }
        onKeyListener?.let {
            window.removeEventListener("keydown", it)
            window.removeEventListener("keyup", it)
        }
        onCopyCaptureListener?.let { rootContainer.removeEventListener("copy", it, true) }
        onPointerDownListener?.let { rootContainer.removeEventListener("pointerdown", it) }
        onMouseDownListener?.let { rootContainer.removeEventListener("mousedown", it) }
        onPointerMoveListener?.let { window.removeEventListener("pointermove", it) }
        onPointerUpListener?.let { window.removeEventListener("pointerup", it) }
        onPointerCancelListener?.let { window.removeEventListener("pointercancel", it) }
        onWheelListener?.let { rootContainer.removeEventListener("wheel", it) }
        onDarkModeChangeListener?.let { darkModeMediaQuery?.removeEventListener("change", it) }
        shadowDomMap.values.forEach { it.remove() }
        shadowDomMap.clear()
        nodeDomMap.values.forEach { it.remove() }
        nodeDomMap.clear()
        nodeStateMap.clear()
        _layoutNodes.clear()
    }
}

private var baseDomStylesInjected = false

private fun ensureBaseDomStyles() {
    if (baseDomStylesInjected) return
    val head = document.head ?: return
    baseDomStylesInjected = true
    val style = document.createElement("style")
    style.setAttribute("data-luta-base-reset", "true")
    style.textContent = """
        div[data-luta-node],
        button[data-luta-node],
        [data-luta-clickable="true"],
        [role="textbox"] {
            user-select: none;
            -webkit-user-select: none;
        }
        button[data-luta-node] {
            appearance: none;
            -webkit-appearance: none;
            background: transparent;
            border: none;
            padding: 0;
            margin: 0;
            font: inherit;
            color: inherit;
            text-align: inherit;
        }
        span[data-luta-text] {
            pointer-events: auto;
            user-select: text;
            -webkit-user-select: text;
            cursor: text;
        }
        [data-luta-clickable="true"] span[data-luta-text],
        [role="textbox"] span[data-luta-text] {
            user-select: none;
            -webkit-user-select: none;
            pointer-events: none;
            cursor: inherit;
        }
        [data-luta-ime="true"] {
            appearance: none;
            -webkit-appearance: none;
            background: transparent;
            border: none;
            outline: none;
            padding: 0;
            margin: 0;
            pointer-events: auto;
            user-select: text;
            -webkit-user-select: text;
            cursor: text;
        }
        form[data-luta-form="true"] {
            appearance: none;
            -webkit-appearance: none;
            background: transparent;
            border: none;
            margin: 0;
            padding: 0;
            pointer-events: none;
        }
    """.trimIndent()
    head.appendChild(style)
}

@Suppress("OPT_IN_USAGE")
private fun addNonPassiveWheelListener(
    target: HTMLElement,
    handler: (org.w3c.dom.events.Event) -> Unit
): Unit = js("target.addEventListener('wheel', handler, { passive: false })")

@Suppress("OPT_IN_USAGE")
private fun readWheelDeltaX(event: org.w3c.dom.events.Event): Double =
    js("Number(event.deltaX) || 0")

@Suppress("OPT_IN_USAGE")
private fun readWheelDeltaY(event: org.w3c.dom.events.Event): Double =
    js("Number(event.deltaY) || 0")

@Suppress("OPT_IN_USAGE")
private fun readWheelDeltaMode(event: org.w3c.dom.events.Event): Int =
    js("Number(event.deltaMode) || 0")

internal object DomFrameClock : MonotonicFrameClock {
    override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R =
        suspendCancellableCoroutine { continuation ->
            val id = window.requestAnimationFrame { time ->
                val nanos = (time * 1_000_000.0).toLong()
                val result = runCatching { onFrame(nanos) }
                Snapshot.sendApplyNotifications()
                continuation.resumeWith(result)
            }
            continuation.invokeOnCancellation {
                window.cancelAnimationFrame(id)
            }
        }
}

internal object DomUriHandler : UriHandler {
    private val allowedSchemes = setOf("https", "http", "mailto", "tel")

    override fun openUri(uri: String) {
        val trimmed = uri.trim()
        if (trimmed.isEmpty()) return
        val normalized = buildString(trimmed.length) {
            for (ch in trimmed) {
                if (ch > ' ') append(ch)
            }
        }
        if (normalized.isEmpty() || normalized.startsWith("//")) return
        var endOfPrefix = normalized.length
        for (i in normalized.indices) {
            val ch = normalized[i]
            if (ch == '/' || ch == '?' || ch == '#') {
                endOfPrefix = i
                break
            }
        }
        val colonIdx = normalized.indexOf(':')
        if (colonIdx in 0 until endOfPrefix) {
            val scheme = normalized.substring(0, colonIdx).lowercase()
            if (scheme !in allowedSchemes) return
        }
        window.open(trimmed, "_blank", "noopener,noreferrer")
    }
}

@Suppress("OPT_IN_USAGE")
private fun isImeComposingKey(ke: KeyboardEvent): Boolean =
    js("Boolean(ke.isComposing || ke.keyCode === 229 || ke.key === 'Process')")

@Suppress("OPT_IN_USAGE")
private fun clearStaticDomTextSelection(): Unit =
    js(
        """(function() {
        var sel = window.getSelection();
        if (sel && !sel.isCollapsed) {
            sel.removeAllRanges();
        }
    })()"""
    )

@Suppress("OPT_IN_USAGE")
private fun hasStaticDomTextSelection(rootContainer: HTMLElement): Boolean =
    js(
        """(function() {
        var sel = window.getSelection();
        if (!sel || sel.isCollapsed || sel.rangeCount === 0 || !sel.toString()) return false;
        var anchor = sel.anchorNode;
        if (!anchor) return false;
        var el = anchor.nodeType === 1 ? anchor : anchor.parentElement;
        if (!el || !rootContainer.contains(el)) return false;
        return !el.closest('[data-luta-ime="true"], [role="textbox"]');
    })()"""
    )

private object IdentityPositionCalculator : PositionCalculator {
    override fun screenToLocal(positionOnScreen: Offset): Offset = positionOnScreen
    override fun localToScreen(localPosition: Offset): Offset = localPosition
}
