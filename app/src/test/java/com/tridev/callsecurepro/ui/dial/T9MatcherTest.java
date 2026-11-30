package com.tridev.callsecurepro.ui.dial;
import org.junit.Test;
import static org.junit.Assert.*;
public class T9MatcherTest {
    @Test public void highlightsTej() { assertArrayEquals(new int[]{0,3},T9Matcher.nameMatch("Tejas Kumar","835")); }
    @Test public void matchesNumberAcrossSpaces() { assertArrayEquals(new int[]{4,8},T9Matcher.numberMatch("+91 83 500","835")); }
    @Test public void matchesSecondName() { assertArrayEquals(new int[]{6,9},T9Matcher.nameMatch("Tejas Kumar","586")); }
    @Test public void emptyAndNoMatch() { assertNull(T9Matcher.nameMatch("Tejas","")); assertNull(T9Matcher.numberMatch("123","835")); }
}
