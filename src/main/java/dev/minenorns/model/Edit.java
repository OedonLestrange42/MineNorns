package dev.minenorns.model;

import java.util.List;

/** Optimistic concurrency token prevents overwriting another editor's changes. */
public record Edit(String action, Norn norn, long revision, boolean editsLife, NetworkEdit network, Atlas atlas) {
    public Edit(String action, Norn norn, long revision, boolean editsLife, NetworkEdit network) {
        this(action, norn, revision, editsLife, network, null);
    }

    public Edit withAtlas(Atlas changes) {
        return new Edit(action, norn, revision, editsLife, network, changes);
    }
    public Edit(String action, Norn norn, long revision, boolean editsLife) {
        this(action, norn, revision, editsLife, null);
    }

    public static Edit network(long revision, NetworkEdit edit) {
        return new Edit("network", null, revision, false, edit);
    }

    // Older dashboards omit editsLife, which Gson reads as false.
    public Edit(String action, Norn norn, long revision) {
        this(action, norn, revision, true);
    }

    /** A legacy profile close to the packet limit must still be removable. */
    public static Edit delete(Entry entry) {
        Norn npc = entry.norn();
        Norn compact = new Norn(npc.id(), npc.name(), npc.skin(), npc.gender(), npc.home(), npc.determined(),
                npc.tolerance(), List.of(), List.of(), npc.alive(), npc.event());
        return new Edit("delete", compact, entry.revision());
    }

    public Norn preservingBriefOf(Norn previous) {
        if (editsLife || previous.life().equals(norn.life())) return norn;
        return new Norn(norn.id(), norn.name(), norn.skin(), norn.gender(), norn.home(), norn.determined(),
                norn.tolerance(), norn.route(), norn.dialogue(), norn.alive(), norn.event(), norn.tree(),
                norn.backstory(), previous.life());
    }
}
