package androidx.compose.ui.viewinterop

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import org.w3c.dom.HTMLElement

private val NoOpCallback: Any.() -> Unit = {}

@ExperimentalComposeUiApi
@Composable
fun <T : HTMLElement> WebElementView(
    factory: () -> T,
    modifier: Modifier = Modifier,
    update: (T) -> Unit = NoOpCallback,
    onRelease: (T) -> Unit = NoOpCallback,
    onReset: ((T) -> Unit)? = null,
) {
    InternalWebElementView(
        factory = factory,
        modifier = modifier,
        update = update,
        onRelease = onRelease,
        onReset = onReset,
    )
}
