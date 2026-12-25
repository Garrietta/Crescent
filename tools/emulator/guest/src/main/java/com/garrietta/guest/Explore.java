package com.garrietta.guest;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityEvent;

/** Turns on exploring by touch, as TalkBack does: a finger then reads things out instead of pressing them. Says nothing itself. */
public class Explore extends AccessibilityService {
    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }

    @Override public void onInterrupt() { }
}
