package dev.wearpointer.phone

import dev.wearpointer.PointerRuntime
import dev.wearpointer.phone.input.LeftButton

/** Input state shared by the activity (volume keys), the pad and the service. */
object PhoneInput {
    /** The single owner of the left button: see [LeftButton]. */
    val leftButton = LeftButton(
        object : LeftButton.Sink {
            override fun click(downNs: Long) = PointerRuntime.leftClick(downNs)
            override fun press(downNs: Long) = PointerRuntime.drag(down = true, eventNs = downNs)
            override fun release(upNs: Long) = PointerRuntime.drag(down = false, eventNs = upNs)
        },
    )
}
