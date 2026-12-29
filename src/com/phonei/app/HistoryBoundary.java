package com.phonei.app;

/**
 * Index of the first message eligible for saving in the visible conversation.
 * Enabling history starts after existing messages, without erasing them or
 * copying their contents. Rotate/reset this boundary with the actual chat list.
 */
final class HistoryBoundary {
    private int first;
    void beginAfter(int messageCount){first=Math.max(0,messageCount);}
    void removedPrefix(int removed){if(removed>0)first=Math.max(0,first-removed);}
    void reset(){first=0;}
    int startIndex(int messageCount){return Math.min(first,Math.max(0,messageCount));}
}
