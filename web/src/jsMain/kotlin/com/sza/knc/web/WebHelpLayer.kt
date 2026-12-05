package com.sza.knc.web

import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.get

internal class WebHelpLayer(
    private val dialog: HTMLElement,
    private val panel: HTMLElement,
    private val markers: HTMLElement,
    private val closeButton: HTMLButtonElement,
    private val helpToggle: HTMLButtonElement,
    private val showAnswer: (HTMLElement?) -> Unit,
) {
    private data class Marker(val target: HTMLElement, val button: HTMLButtonElement)
    private data class ScrollPosition(val element: HTMLElement, val left: Double, val top: Double)

    private var entries = emptyList<Marker>()
    private var scrollPositions = emptyList<ScrollPosition>()
    private var previousFocus: HTMLElement? = null
    private var helpButton: HTMLElement? = null

    val isOpen: Boolean get() = dialog.hasAttribute("open")

    init {
        closeButton.addEventListener("click", { close() })
        helpToggle.addEventListener("click", { close() })
        dialog.addEventListener("click", { event ->
            if (event.target == dialog) close()
        })
        dialog.addEventListener("close", {
            if (!isOpen) {
                previousFocus?.asDynamic()?.focus(js("({preventScroll: true})"))
                for (position in scrollPositions) {
                    position.element.scrollLeft = position.left
                    position.element.scrollTop = position.top
                }
                previousFocus = null
                helpButton = null
                scrollPositions = emptyList()
                entries = emptyList()
                markers.textContent = ""
            }
        })
        window.addEventListener("resize", { positionMarkers() })
        document.addEventListener("scroll", { positionMarkers() }, true)
    }

    fun open(surface: HTMLElement, anchor: String?, label: (HTMLElement) -> String) {
        if (isOpen) return
        previousFocus = document.activeElement as? HTMLElement
        helpButton = surface.querySelector(".knc-help-button") as? HTMLElement
        helpToggle.title = closeButton.textContent.orEmpty()
        helpToggle.setAttribute("aria-label", helpToggle.title)
        scrollPositions = listOfNotNull(
            document.scrollingElement as? HTMLElement,
            surface,
            surface.querySelector(".knc-dialog-body") as? HTMLElement,
        ).distinct().map { ScrollPosition(it, it.scrollLeft, it.scrollTop) }
        markers.textContent = ""
        val targets = surface.querySelectorAll("[data-help-anchor]")
        var visibleNumber = 0
        entries = (0 until targets.length)
            .mapNotNull { index ->
                val target = targets[index] as? HTMLElement ?: return@mapNotNull null
                if (target.getBoundingClientRect().let { it.width <= 0.0 || it.height <= 0.0 }) return@mapNotNull null
                val button = document.createElement("button") as HTMLButtonElement
                val number = (++visibleNumber).toString()
                val name = label(target)
                button.type = "button"
                button.className = "knc-help-marker"
                button.textContent = number
                button.title = name
                button.setAttribute("aria-label", "$number. $name")
                button.addEventListener("focus", { reveal(target) })
                button.addEventListener("click", { reveal(target) })
                button.addEventListener("pointerenter", {
                    positionPanel(target)
                    showAnswer(target)
                })
                markers.appendChild(button)
                Marker(target, button)
            }

        panel.classList.remove("knc-help-panel-start")
        val selected = entries.firstOrNull { it.target.getAttribute("data-help-anchor") == anchor }
        showAnswer(null)
        dialog.asDynamic().showModal()
        positionMarkers()
        if (selected == null) closeButton.focus() else selected.button.focus()
    }

    fun close() {
        if (isOpen) dialog.asDynamic().close()
    }

    private fun reveal(target: HTMLElement) {
        val body = target.closest(".knc-dialog-body")
        val rect = target.getBoundingClientRect()
        val clip = body?.getBoundingClientRect()
        if (rect.top < 0 || rect.bottom > window.innerHeight ||
            (clip != null && (rect.top < clip.top || rect.bottom > clip.bottom))
        ) {
            target.asDynamic().scrollIntoView(js("({block: 'center', inline: 'nearest', behavior: 'instant'})"))
        }
        positionPanel(target)
        showAnswer(target)
        positionMarkers()
    }

    private fun positionPanel(target: HTMLElement) {
        panel.classList.toggle("knc-help-panel-start", target.getBoundingClientRect().top > window.innerHeight / 2)
    }

    private fun positionMarkers() {
        if (!isOpen) return
        val rtl = document.documentElement?.getAttribute("dir") == "rtl"
        val helpRect = helpButton?.getBoundingClientRect()
        helpToggle.hidden = helpRect == null || helpRect.top < 0 || helpRect.bottom > window.innerHeight
        if (helpRect != null && !helpToggle.hidden) {
            helpToggle.style.left = "${helpRect.left}px"
            helpToggle.style.top = "${helpRect.top}px"
            helpToggle.style.width = "${helpRect.width}px"
            helpToggle.style.height = "${helpRect.height}px"
        }
        for ((target, button) in entries) {
            val rect = target.getBoundingClientRect()
            val clippingBody = target.closest(".knc-dialog-body")?.getBoundingClientRect()
            val x = if (rtl) rect.left else rect.right
            val top = maxOf(0.0, clippingBody?.top ?: 0.0)
            val bottom = minOf(window.innerHeight.toDouble(), clippingBody?.bottom ?: rect.bottom)
            val visible = rect.bottom > top && rect.top < bottom && rect.width > 0 && rect.height > 0
            button.classList.toggle("knc-help-marker-offscreen", !visible)
            if (visible) {
                val halfWidth = button.offsetWidth / 2.0
                val halfHeight = button.offsetHeight / 2.0
                button.style.left = "${x.coerceIn(halfWidth, maxOf(halfWidth, window.innerWidth - halfWidth))}px"
                button.style.top = "${maxOf(rect.top, top, halfHeight)}px"
            }
        }
    }
}
