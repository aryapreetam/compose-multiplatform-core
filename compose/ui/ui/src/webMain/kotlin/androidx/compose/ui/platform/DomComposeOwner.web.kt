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
import androidx.compose.runtime.retain.ForgetfulRetainedValuesStore
import androidx.compose.runtime.retain.RetainedValuesStore
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.SessionMutex
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.autofill.Autofill
import androidx.compose.ui.autofill.AutofillManager
import androidx.compose.ui.autofill.AutofillTree
import androidx.compose.ui.draganddrop.DragAndDropManager
import androidx.compose.ui.draganddrop.DragAndDropNode
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.focus.FocusOwner
import androidx.compose.ui.focus.FocusOwnerImpl
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.DomCanvas
import androidx.compose.ui.graphics.DomDevDiagnostics
import androidx.compose.ui.graphics.DomTextPaintStyle
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.XorDstOverCircle
import androidx.compose.ui.graphics.layer.DomGraphicsContext
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.pointer.BrowserCursor
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerIconService
import androidx.compose.ui.input.pointer.PointerInputEventProcessor
import androidx.compose.ui.layout.RootMeasurePolicy
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.modifier.ModifierLocalManager
import androidx.compose.ui.navigationevent.WebBackNavigationEventInput
import androidx.compose.ui.node.LayoutNode
import androidx.compose.ui.node.LayoutNodeDrawScope
import androidx.compose.ui.node.MeasureAndLayoutDelegate
import androidx.compose.ui.node.NodeCoordinator
import androidx.compose.ui.node.Nodes
import androidx.compose.ui.node.OwnedLayer
import androidx.compose.ui.node.Owner
import androidx.compose.ui.node.OwnerSnapshotObserver
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.node.requireLayoutNode
import androidx.compose.ui.semantics.EmptySemanticsModifier
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.spatial.RectManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.DomFontRegistry
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.input.TextInputService
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.DomWebInteropViewHolder
import androidx.compose.ui.viewinterop.InteropView
import androidx.compose.ui.window.ComposeViewportConfiguration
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
import kotlin.coroutines.CoroutineContext
import kotlin.math.abs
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
import org.w3c.dom.HTMLElement
import org.w3c.dom.MediaQueryList
import org.w3c.dom.Node
import org.w3c.dom.events.Event
import org.w3c.dom.events.KeyboardEvent

private val LocalLutaHmrGeneration = staticCompositionLocalOf { 0 }

@OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
internal class DomComposeOwner(
    val rootContainer: HTMLElement,
    override val density: Density = Density(1f),
    val isPopup: Boolean = false,
    val initialSavedState: Map<String, List<Any?>>? = null,
    val configuration: ComposeViewportConfiguration = ComposeViewportConfiguration(),
    val initialLayoutDirection: LayoutDirection? = null,
) : Owner {
    private val runtimeRegistered: Unit = registerDomComposeImplementation()
    private val insetsManager: WebWindowInsetsManager? =
        if (!isPopup && configuration.enableBrowserWindowInsets) {
            WebWindowInsetsManager(
                densityProvider = { density },
                canvas = rootContainer,
                onInsetsChanged = {
                    Snapshot.sendApplyNotifications()
                    requestLayoutPass()
                },
            )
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
    private var activeCapturedEditableTextStyle: DomTextPaintStyle? = null

    private val domTextInputService: DomTextInputService = DomTextInputService(
        rootContainer = rootContainer,
        onStateCommitted = {
            Snapshot.sendApplyNotifications()
            requestLayoutPass()
        },
        onForwardKeyEvent = { ke -> focusController.handleKeyEvent(ke) },
        onNativeBlur = { focusController.clearFocusFromNativeBlur() },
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

    private var backNavigationInput: WebBackNavigationEventInput? = null
    private val focusController: DomFocusController = DomFocusController(
        rootContainer = rootContainer,
        domTextInputService = domTextInputService,
        inputModeManager = inputModeManager,
        focusOwnerProvider = { focusOwner },
        activeEditableRootProvider = { activeEditableRootNode },
        drainEndApplyChanges = { drainEndApplyChangesListeners() },
        onRequestLayoutPass = { requestLayoutPass() },
        onEscapeBack = { backNavigationInput?.dispatchEscapeBack() == true },
    )
    override val focusOwner: FocusOwner = FocusOwnerImpl(focusController, this)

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
    private val layoutDirectionState = mutableStateOf(
        initialLayoutDirection ?: detectDocumentLayoutDirection(rootContainer)
    )
    override val layoutDirection: LayoutDirection
        get() = layoutDirectionState.value

    override var showLayoutBounds: Boolean = false
    override val snapshotObserver: OwnerSnapshotObserver = OwnerSnapshotObserver { it.invoke() }
    override val modifierLocalManager: ModifierLocalManager = ModifierLocalManager(this)

    private val coroutineJob = Job()
    override val coroutineContext: CoroutineContext = Dispatchers.Main + coroutineJob + DomFrameClock
    private val coroutineScope = CoroutineScope(coroutineContext)

    override val dragAndDropManager: DragAndDropManager = object : DragAndDropManager {
        override val modifier: Modifier = Modifier
        override val isRequestDragAndDropTransferRequired: Boolean = false
        override fun requestDragAndDropTransfer(node: DragAndDropNode, offset: Offset) {
            DomDevDiagnostics.warnUnsupportedOnce(
                apiKey = "DragAndDropManager",
                message = "Compose DragAndDropManager is not implemented on the DOM renderer. Use HtmlElementView HTML5 drag-and-drop or Engine.CANVAS."
            )
        }
        override fun registerTargetInterest(target: DragAndDropTarget) {
            DomDevDiagnostics.warnUnsupportedOnce(
                apiKey = "DragAndDropManager",
                message = "Compose DragAndDropManager is not implemented on the DOM renderer. Use HtmlElementView HTML5 drag-and-drop or Engine.CANVAS."
            )
        }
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

    private val nodeDomMap = mutableMapOf<LayoutNode, HTMLElement>()
    private val nodeStateMap = mutableMapOf<LayoutNode, NodeDomState>()
    private val shadowDomMap = mutableMapOf<LayoutNode, HTMLElement>()
    private val drawContext = DomLayerDrawContext()
    internal var windowOffset: IntOffset = IntOffset.Zero
    private var semanticsGeneration: Int = 0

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
    private var detachPointerEvents: (() -> Unit)? = null
    private var disconnectDirObserver: (() -> Unit)? = null
    private var lastPointerUpTimestamp: Double = 0.0
    private val onCommitAffectingDraw: (LayoutNode) -> Unit = { node ->
        nodeStateMap[node]?.drawDirty = true
        requestLayoutPass()
    }

    private var onResizeListener: ((Event) -> Unit)? = null
    private var onWindowFocusListener: ((Event) -> Unit)? = null
    private var onWindowBlurListener: ((Event) -> Unit)? = null
    private var onKeyListener: ((Event) -> Unit)? = null
    private var onCopyCaptureListener: ((Event) -> Unit)? = null
    private var darkModeMediaQuery: MediaQueryList? = null
    private var onDarkModeChangeListener: ((Event) -> Unit)? = null
    private val systemThemeState = mutableStateOf(detectSystemTheme())

    init {
        ensureBaseDomStyles()
        snapshotObserver.startObserving()
        // Keep physical CSS Flexbox/Grid/Absolute coordinates invariant even when <html dir="rtl">.
        rootContainer.style.setProperty("direction", "ltr")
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
            if (initialLayoutDirection == null) {
                disconnectDirObserver = observeDocumentDirChanges { nextDir ->
                    if (layoutDirectionState.value != nextDir) {
                        layoutDirectionState.value = nextDir
                        root.layoutDirection = nextDir
                        Snapshot.sendApplyNotifications()
                        requestLayoutPass()
                    }
                }
            }
            val backInput = WebBackNavigationEventInput(
                onAfterBackDispatched = {
                    Snapshot.sendApplyNotifications()
                    drainEndApplyChangesListeners()
                    requestLayoutPass()
                },
            )
            backNavigationInput = backInput
            domArchitectureComponentsOwner.navigationEventDispatcher.addInput(backInput)
        }

        syncWindowInfoSize()
        val onResize: (Event) -> Unit = {
            syncWindowInfoSize()
            insetsManager?.onCanvasResized(rootContainer)
            Snapshot.sendApplyNotifications()
            requestLayoutPass()
        }
        onResizeListener = onResize
        window.addEventListener("resize", onResize)

        val onWinFocus: (Event) -> Unit = {
            if (!windowInfoImpl.isWindowFocused) {
                windowInfoImpl.isWindowFocused = true
                Snapshot.sendApplyNotifications()
                requestLayoutPass()
            }
        }
        val onWinBlur: (Event) -> Unit = {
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
        detachPointerEvents = attachDomPointerEvents(
            rootContainer = rootContainer,
            domTextInputService = domTextInputService,
            pointerInputEventProcessor = pointerInputEventProcessor,
            activeEditableRootNode = { activeEditableRootNode },
            nodeDomMap = nodeDomMap,
            onPointerUpTimestamp = { ts -> lastPointerUpTimestamp = ts },
            onRequestLayoutPass = { requestLayoutPass() },
        )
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
            val listener: (Event) -> Unit = {
                systemThemeState.value = if (mq.matches) SystemTheme.Dark else SystemTheme.Light
                Snapshot.sendApplyNotifications()
                requestLayoutPass()
            }
            onDarkModeChangeListener = listener
            mq.addEventListener("change", listener)
        } catch (_: Throwable) {
        }
    }

    private fun setupKeyboardEvents() {
        val onKey: (Event) -> Unit = { e ->
            val ke = e as? KeyboardEvent
            if (
                ke != null &&
                !ke.defaultPrevented &&
                !domTextInputService.isComposing &&
                !isImeComposingKey(ke)
            ) {
                val activeEl = document.activeElement
                val activeTag = activeEl?.tagName?.lowercase()
                val isTextControl = activeTag == "input" || activeTag == "textarea"
                val isInteropFocusKey = isTextControl &&
                    (ke.key == "Tab" || ke.key == "Escape") &&
                    isElementInsideInteropJs(activeEl, rootContainer)
                if (!isTextControl || isInteropFocusKey) {
                    if (focusController.handleKeyEvent(ke)) {
                        ke.preventDefault()
                    }
                }
            }
        }
        onKeyListener = onKey
        window.addEventListener("keydown", onKey)
        window.addEventListener("keyup", onKey)
        val onCopyCapture: (Event) -> Unit = { e ->
            if (hasStaticDomTextSelection(rootContainer)) {
                e.stopPropagation()
            }
        }
        onCopyCaptureListener = onCopyCapture
        rootContainer.addEventListener("copy", onCopyCapture, true)
    }

    private fun applyContainerLayoutPlan(
        hostEl: HTMLElement,
        state: NodeDomState,
        plan: ContainerLayoutPlan,
    ) {
        if (plan == state.lastLayoutPlan) return
        state.lastLayoutPlan = plan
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
            val synced = syncNodeElementAndSemantics(
                node = node,
                existing = element,
                state = state,
                semanticsGeneration = semanticsGeneration,
                lastPointerUpTimestamp = { lastPointerUpTimestamp },
                onRequestLayoutPass = { requestLayoutPass() },
            )
            if (element == null) {
                nodeDomMap[node] = synced
            }
            element = synced
        }

        val hostEl = element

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
            val activeFlow = flowStyle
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
        var xorCirclesForNode: List<XorDstOverCircle>? = null

        if (needsDraw) {
            redrewSelf = true
            hostEl.style.setProperty("transform-origin", "")

            var textSpanToCheck: HTMLElement? = null
            var childScan = hostEl.firstElementChild
            while (childScan != null) {
                val next = childScan.nextElementSibling
                val tag = childScan.tagName.lowercase()
                when {
                    childScan.hasAttribute("data-luta-form") -> Unit
                    tag == "svg" && childScan.hasAttribute("data-luta-svg") -> childScan.innerHTML = ""
                    tag == "span" && childScan.hasAttribute("data-luta-text") -> {
                        (childScan as? HTMLElement)?.let {
                            it.setAttribute("data-luta-text-stale", "true")
                            textSpanToCheck = it
                        }
                    }
                    childScan.hasAttribute("data-luta-gradient") ||
                        childScan.hasAttribute("data-luta-img") ||
                        childScan.hasAttribute("data-luta-shadow") -> hostEl.removeChild(childScan)
                }
                childScan = next
            }

            drawContext.currentDrawingElement = hostEl
            drawContext.currentDrawingNode = node
            drawContext.currentDrawingTargetContainer = targetContainer
            drawContext.currentDrawingLocalOffset = localOffset
            drawContext.currentDrawingUsedDecoupledShadow = false
            drawContext.currentDrawingNodeHasShadow = false
            drawContext.currentDrawingHasOuterClip = false
            drawContext.currentDrawingHasLayerTransform = false
            drawContext.currentDrawingUsesFlowPosition = usesFlow
            drawContext.currentDrawingAccumAlpha = 1f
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
            } catch (_: Throwable) {
            } finally {
                state.lastBorderWidthPx = domCanvas.appliedBorderWidthPx
                drawContext.currentDrawingUsesFlowPosition = false
                if (!drawContext.currentDrawingUsedDecoupledShadow) {
                    shadowDomMap.remove(node)?.remove()
                }
                textSpanToCheck?.let { span ->
                    if (span.getAttribute("data-luta-text-stale") == "true" && span.parentElement === hostEl) {
                        hostEl.removeChild(span)
                    }
                }
                state.hasLayerTransform = drawContext.currentDrawingHasLayerTransform
                state.lastXorCircles = xorCirclesForNode
                state.drawDirty = false
                state.layerInvalidated = false
                state.initialized = true
                drawContext.currentDrawingNode = null
                drawContext.currentDrawingElement = null
                drawContext.currentDrawingTargetContainer = null
            }

            if (state.isCheckbox || state.isSwitch || state.isRadioButton) {
                hostEl.style.border = "none"
                hostEl.style.outline = "none"
                hostEl.style.background = "transparent"
                hostEl.style.setProperty("overflow", "visible")
            }
        }

        val childInheritInvalidation = ownLayerInvalidated || inheritedDrawDirty
        var prevNode: Node? = null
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
            val currentPrev = prevNode
            val expectedNext = if (currentPrev == null) hostEl.firstChild else currentPrev.nextSibling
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
                    layoutDirection = activeEditableRootNode?.layoutDirection ?: layoutDirection,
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
        circles: List<XorDstOverCircle>,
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
        scheduleMeasureAndLayout: Boolean,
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
        forceRequest: Boolean,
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
        if (node === activeEditableRootNode) activeEditableRootNode = null
        if (node === activeInnerEditableNode) activeInnerEditableNode = null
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
        explicitLayer: GraphicsLayer?,
    ): OwnedLayer = createDomOwnedLayer(
        drawBlock = drawBlock,
        explicitLayer = explicitLayer,
        drawContext = drawContext,
        density = density,
        ownerLayoutDirection = { layoutDirection },
        nodeStateMap = nodeStateMap,
        shadowDomMap = shadowDomMap,
        isSyncingDom = { isSyncingDom },
        requestLayoutPass = { requestLayoutPass() },
    )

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
                        layoutDirection = activeEditableRootNode?.layoutDirection ?: layoutDirection,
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
                                    layoutDirection = activeEditableRootNode?.layoutDirection ?: layoutDirection,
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
            session = session,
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
        disconnectDirObserver?.invoke()
        disconnectDirObserver = null
        backNavigationInput?.let { input ->
            domArchitectureComponentsOwner.navigationEventDispatcher.removeInput(input)
            input.dispose()
        }
        backNavigationInput = null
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
        detachPointerEvents?.invoke()
        detachPointerEvents = null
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

private fun detectDocumentLayoutDirection(rootContainer: HTMLElement): LayoutDirection {
    return try {
        val raw = readEffectiveDirJs(rootContainer)
        if (raw.equals("rtl", ignoreCase = true)) LayoutDirection.Rtl else LayoutDirection.Ltr
    } catch (_: Throwable) {
        LayoutDirection.Ltr
    }
}

private fun observeDocumentDirChanges(onChange: (LayoutDirection) -> Unit): () -> Unit {
    return try {
        observeDocDirJs { isRtl ->
            onChange(if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr)
        }
    } catch (_: Throwable) {
        {}
    }
}

@Suppress("OPT_IN_USAGE")
private fun readEffectiveDirJs(rootContainer: HTMLElement): String = js(
    """(function() {
        var explicit = rootContainer.getAttribute('dir') || (document.documentElement && document.documentElement.getAttribute('dir'));
        if (explicit) return String(explicit).toLowerCase();
        var cs = typeof getComputedStyle === 'function' ? getComputedStyle(document.documentElement || rootContainer) : null;
        return cs && cs.direction ? String(cs.direction).toLowerCase() : 'ltr';
    })()"""
)

@Suppress("OPT_IN_USAGE")
private fun observeDocDirJs(onRtlChanged: (Boolean) -> Unit): () -> Unit = js(
    """(function() {
        if (typeof MutationObserver === 'undefined' || !document.documentElement) {
            return function() {};
        }
        var obs = new MutationObserver(function() {
            var dir = String(document.documentElement.getAttribute('dir') || '').toLowerCase();
            onRtlChanged(dir === 'rtl');
        });
        obs.observe(document.documentElement, { attributes: true, attributeFilter: ['dir'] });
        return function() { obs.disconnect(); };
    })()"""
)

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
