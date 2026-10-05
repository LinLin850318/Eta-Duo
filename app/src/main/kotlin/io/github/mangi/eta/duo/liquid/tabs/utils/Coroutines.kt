// Adapted from SideKey / Kyant Backdrop for ShizukuNext; modified namespace and compatibility.
package io.github.mangi.eta.duo.liquid.tabs.utils

suspend fun awaitFrame() {
    kotlinx.coroutines.android.awaitFrame()
}
