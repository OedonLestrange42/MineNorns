package dev.minenorns.model;

/** Snapshot sent to editors. Revision changes only when authored data or life changes. */
public record Entry(Norn norn, Point position, String phase, long revision, int activeNode,
                    NetworkView network) {
    public Entry(Norn norn, Point position, String phase, long revision, int activeNode) {
        this(norn, position, phase, revision, activeNode, null);
    }
}
