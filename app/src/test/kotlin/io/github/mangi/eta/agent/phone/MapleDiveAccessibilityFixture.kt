package io.github.mangi.eta.agent.phone

import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import org.robolectric.Robolectric
import org.robolectric.util.ReflectionHelpers

internal fun connectMapleDiveAccessibility() =
    Robolectric.buildService(AgentAccessibilityService::class.java).create().also {
        ReflectionHelpers.callInstanceMethod<Unit>(it.get(), "onServiceConnected")
    }
