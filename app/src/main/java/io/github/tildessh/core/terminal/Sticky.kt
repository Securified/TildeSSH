package io.github.tildessh.core.terminal

/** A modifier on the key row: tap once for the next key, twice to lock. */
enum class Sticky {
    OFF, ONCE, LOCKED;

    fun next() = when (this) {
        OFF -> ONCE
        ONCE -> LOCKED
        LOCKED -> OFF
    }

    fun consumed() = if (this == ONCE) OFF else this
}
