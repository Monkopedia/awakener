package com.monkopedia.awakener.wm

import com.monkopedia.awakener.config.Flags
import com.monkopedia.awakener.config.Requirement
import com.monkopedia.awakener.config.Config
import com.monkopedia.awakener.registry.RegistryFlags

/**
 * What a configured name that is written into compositor commands as it stands has to be made
 * of: ASCII letters, digits, `.`, `_` and `-`, at least one.
 *
 * For the dock's `app_id` and the dock-mark prefix (#184). Both reach sway unquoted somewhere —
 * the mark prefix in `mark --add`, the `app_id` in the `{app_id}` of the dock command — and
 * measured on sway 1.12 a prefix of `x;exec touch <f>;` ran the `exec`. Neither is window-supplied,
 * so this is not a defence against the desktop: it makes a typo a reported problem that degrades to
 * the default instead of a different command. The `no_focus` criteria are escaped by [Criteria]
 * regardless, because `.` is in this set and is a regex wildcard there.
 */
val PLAIN_NAME: Requirement<String> =
    Flags.requires("one or more ASCII letters, digits, '.', '_' or '-'") { name ->
        name.isNotEmpty() && name.all {
            it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '.' || it == '_' || it == '-'
        }
    }

/** What serialises tree edits — and with them `attach`'s dock claim — against each other. */
enum class AttachLockScope {
    /**
     * This process's mutex, then an exclusive lock on a file per compositor socket, under
     * `$XDG_RUNTIME_DIR/awakener` (the state directory when that is unset). Every hotkey press is
     * its own `awakener-invoke` process, so this is the only scope that serialises two presses.
     * The kernel drops the file lock when its holder dies, so a press that crashed cannot wedge
     * the next one.
     */
    CROSS_PROCESS,

    /**
     * This process's mutex only — the behaviour before #199. Two presses that overlap each
     * snapshot the docks standing before either dock maps, so the first dock to map answers
     * both waits: one surface gets no panel, the other gets two (one sometimes running the other
     * surface's agent), and every concurrent round nests the surface one split deeper.
     */
    PROCESS,
}

/** Which side of the surface the dock sits on. */
enum class DockSide { LEFT, RIGHT }

/**
 * What makes a split container awakener's to share, collapse, re-lay or name (#248). See
 * [WmFlags.splitOwnership].
 */
enum class SplitOwnership {
    /** Only a split carrying the provenance mark the attach that made it put on it. */
    MARKED,

    /** Any split of the right shape, marked or not — the rule before #248. */
    SHAPE,
}

/** What `attach` does with a floating surface (#253). See [WmFlags.floatingSurface]. */
enum class FloatingSurface {
    /** Dock inside a floating split with the surface, on the surface's own rectangle. */
    SPLIT,

    /** Refuse the attach, before anything in the tree is touched. */
    REFUSE,
}

/** What `attach` does with a fullscreen surface (#253). See [WmFlags.fullscreenSurface]. */
enum class FullscreenSurface {
    /** Dock beside any fullscreen surface, floating or tiled. */
    DOCK,

    /** Dock beside a tiled fullscreen surface; refuse a floating one. */
    DOCK_TILED,

    /** Refuse every fullscreen surface, before anything in the tree is touched. */
    REFUSE,
}

/**
 * What a dock gets when sway refuses it its configured width because the split is crowded
 * (#261). See [WmFlags.crowdedWidth].
 */
enum class CrowdedWidth {
    /** The share sway leaves it, with the other windows in the split as they were. */
    AS_SWAY_LEAVES,

    /** Its configured width, taken from the surface beside it, if the surface can spare it. */
    FROM_SURFACE,
}

/** What width a hidden dock comes back at. See [WmFlags.showWidth]. */
enum class ShowWidth {
    /**
     * The share of its split it had when it was hidden, with every other window in the split
     * giving it back in proportion to its own width, so a hide and a show leave the split as they
     * found it.
     */
    AS_HIDDEN,

    /**
     * [WmFlags.dockSizePpt], taken by sway from the other windows in the split: every one in an
     * equal share from sway 1.12, the dock's neighbours alone before it (#269).
     */
    CONFIGURED,
}

/** What a tab is left focused on once dock interaction ends. */
enum class RestingFocus { APP, DOCK }

/** How `attach` works out which tree node is the dock it just spawned. */
enum class DockIdentity {
    /**
     * The node that was not there before. `attach` records the dock-shaped windows standing at
     * the moment of the spawn and takes the one that appears afterwards. Costs the dock program
     * nothing, which is why it is the default — a panel binary that takes no `app_id` argument
     * still works.
     *
     * Its cost is that the wait is only as trustworthy as the shared `app_id`: any *other*
     * window reporting that name which maps before the real dock does gets adopted in its
     * place, marked as this surface's dock, and killed by the eventual `detach`, while the dock
     * that actually spawned is left unmanaged. awakener's own attaches are serialised so they
     * cannot do this to each other — across processes only under the default
     * [WmFlags.attachLockScope] (#199) — but a panel started by hand under the same name is
     * outside that guarantee.
     */
    NEW_NODE,

    /**
     * A dock `app_id` minted per surface — `<dock app_id>-<surface con_id>` — so the criteria that
     * match it name one surface's dock rather than every dock at once.
     *
     * **It removes the accident, not the forgery**, which is the standard
     * [DockMarkScheme.DOCK_SURFACE_AND_NONCE] already states for marks and is reached here for the
     * same reason. What it buys is real: a second panel started by hand under the shared name no
     * longer answers another surface's wait, and awakener's own attaches stop being able to do it
     * to each other by name. What it is not is unguessable. The surface's `con_id` is in
     * `swaymsg -t get_tree` for any process holding `SWAYSOCK`, and an `app_id` is a string a
     * client declares about itself, so a window presenting the minted name is matched exactly as
     * one presenting the shared name is — measured on sway 1.12 (#96), where `foot -a
     * awakener-dock-5` satisfied `[app_id="^awakener-dock-5$"]` against a negative control on a
     * name nothing carried, which sway refused with `No matching node`.
     *
     * This said "immune by construction … nothing else carries the name" until #96. Neither half
     * is enforced by anything: correct it here rather than reasoning from it, because an operator
     * choosing between the two values is choosing on what this paragraph says.
     *
     * Requires the dock command to accept it — see [DockSpec.APP_ID_PLACEHOLDER].
     */
    PER_SURFACE_APP_ID,
}

/** How `attach` keeps the dock off the focus when [WmFlags.dockFocusOnMap] is off. */
enum class FocusSuppression {
    /**
     * Let the dock take focus when it maps and take it back before `attach` returns, inside the
     * section that already holds the tree. Costs a transient steal — 1–2ms across three runs of
     * this code against sway 1.12 — and installs nothing that outlives the attach.
     */
    REFOCUS_AFTER_MAP,

    /**
     * A `no_focus` rule on the dock's `app_id`, issued before the spawn because sway evaluates
     * focus rules when a window maps. No steal at all, at the price of compositor state with no
     * revoke verb: the rule stands until the sway session ends, over every later dock the
     * criteria match.
     */
    NO_FOCUS_RULE,
}

/** What counts as evidence that a tree node is a dock rather than a bindable surface. */
enum class DockRecognition {
    /** The sway mark alone, so that `swaymsg -t get_tree` holds the whole truth. */
    MARK_ONLY,

    /** The mark, or awakener's own record of the docks it stood up this session. */
    MARK_OR_TABLE,
}

/**
 * What the orphan sweep accepts as proof that a node is a dock, before it kills it.
 *
 * Declared narrowest first, and the narrowest is the only one that does not read the *tree* at
 * all: every mark in sway's namespace is reachable from `swaymsg`, measured on 1.12.
 *
 * **"Does not read the tree" is not "cannot be produced by the desktop", and this said the second
 * until #96.** What `attach` records is whichever window answered its wait, and that wait is on an
 * `app_id` the window's own client declares — so a window awakener never spawned could earn the
 * entry [STOOD_UP] reads, carrying no mark and needing to forge nothing. [WmFlags.stoodUpProof] is
 * what decides whether an entry means more than "something answered the wait", and it is the flag
 * to read next: this enum's narrowest value is exactly as strong as that one makes it.
 */
enum class ReapEvidence {
    /**
     * An entry this process wrote when it stood the dock up itself, and nothing else.
     *
     * The only evidence for a kill that no *mark* can produce, which is the claim that survives
     * #96 — it used to say "that no desktop can write", and `attach` writing this entry for a
     * window it identified by `app_id` alone is why that was false. At the default
     * [StoodUpProof.TOKEN_OR_ADOPTED] a window that cannot show the token `attach` put into the
     * dock program's environment is recorded [DockOrigin.ADOPTED] instead, and this value reaps it
     * no more than it reaps a dock that outlived a restart. Under [StoodUpProof.NONE] the older
     * behaviour is back and this sentence is a promise this enum cannot keep.
     *
     * Its price is unchanged and is the mark's own purpose: a dock this process merely adopted is
     * never reaped, which is every dock that outlived an awakener restart.
     */
    STOOD_UP,

    /** A dock mark on the node now, or an entry written when this process stood the dock up. */
    CURRENT,

    /** Whatever enumeration recognises, an adopted node whose mark has since gone included. */
    RECOGNITION,
}

/**
 * What `attach` requires of the window that answered its wait before recording it as one this
 * process stood up.
 *
 * Its own flag because the question is narrow and the answer is destructive: nothing reads
 * [DockOrigin.STOOD_UP] except [WmFlags.reapEvidence], and what it reads it for is a kill.
 *
 * `attach` finds the dock it spawned by `app_id` — [DockIdentity] is the whole of that choice, and
 * *both* its values rest on a name the window's own client declares. So the entry `attach` wrote
 * was only ever evidence that something answered the wait. Measured on sway 1.12 (#96): a `foot -a
 * awakener-dock` started by hand while an attach is waiting is adopted as the dock, marked, moved,
 * resized, and recorded as stood up — with no mark forged and nothing guessed.
 *
 * What the token values add is a per-attach secret put into the *environment* of the process sway
 * `exec`s, checked against `/proc/<pid>/environ` of the window that answered. Three fields, and
 * who can write each is the whole of why this is worth doing:
 *
 * - **`app_id`** is a string the client sets about itself — `xdg_toplevel.set_app_id` — so
 *   presenting one costs nothing and requires knowing nothing;
 * - **`pid`** is not a thing a client can state at all: there is no request carrying one in
 *   `wayland.xml` or `xdg-shell.xml` (zero matches in either, against 463 for `surface` and 3 for
 *   `app_id` as the controls that the files were read). `sway-ipc(7)` calls it the pid of "the
 *   application that owns the window". A node matched on `app_id` is necessarily an xdg-shell
 *   window — the same page documents `app_id` as null for anything else, and shows
 *   `"shell": "xwayland"` beside `"app_id": null` — so the xwayland case, where the pid *is* a
 *   client-set property, is never the window this reads;
 * - **the token** lives in that process's environment, so a forgery has to read it out of `/proc`
 *   and map a window under the dock's name before the real dock does.
 *
 * **It removes the accident, not the forgery**, the same standard
 * [DockMarkScheme.DOCK_SURFACE_AND_NONCE] states for marks. `/proc/<pid>/environ` and `SWAYSOCK`
 * are readable by the same user, and a process already running as that user can drive `swaymsg`
 * and so can already do everything awakener can. This is not a privilege boundary and no value
 * here makes it one.
 */
enum class StoodUpProof {
    /**
     * Whatever answers the wait is recorded as stood up, which is what awakener did before #96.
     *
     * Here so that the older behaviour is reachable without a rebuild — and named for what it is,
     * so that an operator combining it with [ReapEvidence.STOOD_UP] can see that the pair reopens
     * the gap that flag exists to close.
     */
    NONE,

    /**
     * The token decides the *origin*, never the identification.
     *
     * A window that answers the wait and proves the token is [DockOrigin.STOOD_UP]; one that
     * answers and cannot is [DockOrigin.ADOPTED] — docked, marked and torn down by its handle
     * exactly as before, and reaped on its mark under the default [ReapEvidence.CURRENT], but not
     * on awakener's word that it spawned it.
     *
     * The default, because it cannot fail an attach that would otherwise have succeeded: a dock
     * program that scrubs its environment still gets docked, and the only thing it loses is being
     * reaped under [ReapEvidence.STOOD_UP] — a leaked panel, which is the direction this whole
     * flag family already errs in.
     */
    TOKEN_OR_ADOPTED,

    /**
     * The wait itself passes over a window that cannot prove the token, so an interloper is not
     * adopted at all and the attach goes on waiting for the dock it `exec`'d.
     *
     * The strongest value and the one that can fail: a dock program that does not pass its
     * environment through to the process that owns the surface never satisfies this, and every
     * attach then expires on [WmFlags.mapWaitMs] and unwinds. It is the value to reach for on a
     * desktop where the dock command is known to preserve its environment and an adopted stranger
     * would be worse than no dock.
     */
    TOKEN_REQUIRED,
}

/**
 * Where `resolve` gets the durable key it looks a binding up by.
 *
 * Both values answer from `:registry`, and neither ever reads an *agent* out of the dock table —
 * the table holds no agent and never has. What they differ on is the set of windows `resolve`
 * will answer for at all, and so whether that set depends on this session's state.
 */
enum class ResolveKeySource {
    /**
     * The tree node carrying that `con_id`, straight from `get_tree`.
     *
     * `resolve`'s whole path is then one tree read and one registry lookup, and [DockTable] is
     * not reachable from any of it — which is what lets the note's tripwire be *checked* rather
     * than promised.
     */
    TREE,

    /**
     * The window `surfaces()` reports under that `con_id`, or nothing at all.
     *
     * The previous behaviour. Enumeration filters out docks and the windows an in-flight attach
     * has reserved, so under this a window the table is currently hiding resolves as a Drab
     * whatever the durable registry says — a session-scoped answer to the one question the
     * registry exists to answer durably.
     */
    ENUMERATION,
}

/**
 * Who acquires the successor connection when a compositor session ends under a running manager.
 *
 * The two values are the two answers to #33's "reconnection has no owner": the manager, or the
 * caller. They are not points on a scale — one of them makes a manager span sessions, and the other
 * makes a manager the *name* of one session — so the choice reaches [DockHandle] lifetimes and the
 * dock table alike, and both consequences are stated at the flag.
 */
enum class SessionReconnect {
    /**
     * The manager stays broken after the boundary and the caller builds a successor.
     *
     * The previous behaviour, kept reachable because it is a coherent design rather than a defect:
     * a manager is then one session's, every `con_id` it ever handed out belongs to that session,
     * and a caller that retires it with [SwayWindowManager.close] cannot end up with two managers
     * over one tree (#85).
     */
    NEVER,

    /**
     * The next call that needs the compositor acquires a fresh connection, and the repair collector
     * is restarted on it.
     *
     * On demand rather than eagerly, and that is the design agreement rather than laziness: the
     * product does not act unattended, so a reconnection is one act in reaction to a caller — a
     * hotkey press — and never a retry loop or a schedule. Nothing reconnects on a desktop nobody
     * is using, which is the correct amount of work to do on one.
     */
    ON_DEMAND,
}

/** What a [DockHandle] does when the session its `con_id`s belong to has ended. */
enum class StaleHandle {
    /**
     * Refuse, with [CompositorSessionEnded].
     *
     * `con_id`s are minted from a counter that restarts with the compositor, so after a reconnect
     * the id a handle holds is not merely dead — it names whatever window the new session gave it
     * to, which is why refusing is the default rather than the tidy option.
     */
    REFUSE,

    /**
     * Issue the command anyway, against whatever session is live now.
     *
     * The previous behaviour: before reconnection existed, a stale handle could only reach a dead
     * socket and fail, so nothing had to decide. With a successor connection in place the same code
     * path reaches a live compositor with a dead session's ids, and `detach` on one is a `kill`.
     */
    ACT,
}

/** What happens to a dock whose bound surface has gone away. */
enum class OrphanPolicy {
    /** Tear the dock down with its surface. */
    CLOSE,

    /** Leave it standing — useful when debugging, since the tree damage stays visible. */
    LEAVE,
}

/**
 * What a detach does when the residue disposal its `unbind` asked for did not happen.
 *
 * Reached only with `wm.dock.forget_binding_on_detach` on and `registry.binding.forget_residue`
 * at `ARCHIVE` or `DELETE` — `KEEP`, the default, disposes of nothing and cannot fail. What is
 * *not* in question is whether the detach worked: by the time the registry is touched the dock is
 * already down and the binding is already durably gone, so this is a second operation against a
 * second piece of state, and the only choice is how loudly its failure travels.
 */
enum class DetachResidueFailure {
    /**
     * Record it on [SwayWindowManager.residueDisposalFailures] and return normally.
     *
     * The default, and the same call `ResidueOutcome.Failed` itself documents: the forget did
     * succeed, so failing the detach would name the half that worked. It is also what
     * `awakener-registry forget` does one door along — it prints `STILL AT <path>` and exits 3
     * rather than claiming the deletion did not happen.
     */
    REPORT,

    /**
     * Record it and then raise, so the caller's `detach` fails.
     *
     * For a deployment where `registry.binding.forget_residue=DELETE` means the model must be
     * gone: a residue the user asked to be rid of that is still on disk is worth a failed key
     * press. A caller choosing this owns one consequence — [DockHandle.close] bridges to `detach`
     * by launching it on the manager's scope, so a raise from a `close()` lands there rather than
     * at a call site, exactly as `wm.dock.wedged_dock_fails_detach` already does.
     */
    RAISE,
}

/**
 * Who names the tab of the container a dock is standing in.
 *
 * A tab holding a woken surface is a split container, and sway names one of those out of its own
 * layout description: `H[chromium awakener-dock]` where the page title used to be (#177). So the
 * choice is between awakener putting the surface's own title back and the compositor's synthetic
 * name standing.
 */
enum class TabTitleSource {
    /**
     * awakener sets the container's title to the surface's own, and keeps it there.
     *
     * The default, because it is the behaviour that would have been hard-coded: the tab reads
     * what it read before the agent was woken, which is the whole of what #177 asks for. It costs
     * one compositor command per attach, one per restore, and one per title change on a woken
     * surface — and the last of those is why `wm.events.enabled` matters here: with events off
     * nothing observes a title change, so the tab holds whatever the title was when the dock went
     * up. That is a stale title rather than a wrong mechanism, and it is stated rather than
     * fixed, because attaching a dock deliberately does not depend on the event connection.
     *
     * A title the *window* chose is bytes any web page can pick, so what reaches the compositor
     * is escaped — see `TabTitle`, which is where the injection this would otherwise be lives.
     */
    SURFACE,

    /**
     * Leave the container alone, which is sway's synthetic name and the pre-#177 behaviour.
     *
     * Here so the mechanism can be switched off against a live desktop without a rebuild, and
     * for anyone who would rather see the layout description than a title awakener interpolated.
     * A detach still resets a container this manager titled, so turning it off does not strand a
     * title already set.
     */
    COMPOSITOR,
}

/**
 * Runtime switches for the window-management layer.
 *
 * Every one of these is a behaviour that the sway probe on 2026-07-30 showed to be a genuine
 * choice rather than a fact, so none of them are constants. See
 * `docs/findings/2026-07-30-sway-binding-probe.md`.
 */
object WmFlags {
    val dockSide = Flags.enum(
        "wm.dock.side",
        DockSide.RIGHT,
        "Which side of the surface the dock is placed on.",
    )

    val dockSizePpt = Flags.int(
        "wm.dock.size_ppt",
        30,
        "Dock width as a percentage of the tab, applied when an attach places the dock. A " +
            "show applies it only under wm.dock.show_width=CONFIGURED, or under AS_HIDDEN when " +
            "the hide recorded no share, or the dock comes back into a different split that " +
            "its old one cannot be widened around (see wm.dock.show_width).",
    )

    val crowdedWidth = Flags.enum(
        "wm.dock.crowded_width",
        CrowdedWidth.AS_SWAY_LEAVES,
        "What a dock gets when sway will not give it the width an attach or a show asks for " +
            "(#261): wm.dock.size_ppt, or the share it was hidden at under " +
            "wm.dock.show_width=AS_HIDDEN. sway takes a " +
            "resize from every window in the split at once (from the dock's neighbours alone " +
            "before sway 1.12) and refuses it outright when any one of them " +
            "would end under 100 px, which several docks on one surface reach: the oldest is " +
            "squeezed towards that floor. AS_SWAY_LEAVES: the dock keeps the share sway gave it " +
            "on tiling — 25% of a split of four, 20% of five — and nothing else moves. " +
            "FROM_SURFACE: one more resize, after the attach or show, takes the shortfall from " +
            "the surface beside the dock alone, unless that would put the surface under the " +
            "floor; the cost is a second layout reaching the screen.",
    )

    val showWidth = Flags.enum(
        "wm.dock.show_width",
        ShowWidth.AS_HIDDEN,
        "What width a hidden dock comes back at (#264). AS_HIDDEN: the share of its split it " +
            "had when it was hidden, remembered on the dock as a mark, with the surface and the " +
            "other docks each giving up width in proportion to their own, which is how the hide " +
            "handed it out, so a hide and a show leave the surface where they found it. Two " +
            "exceptions: where that would take some window in the split under sway's 100 px " +
            "floor, the show falls back to resizing the dock as CONFIGURED does; and a dock that " +
            "comes back into a different split from the one it was hidden from, because a window " +
            "of the user's took that one over (#256), gets its width back by widening the " +
            "surface's side of the old split first, every other window there giving back what " +
            "the hides of docks out of it gave it, the user's included (#267) — and " +
            "wm.dock.size_ppt where the old split is not directly around the surface's, where " +
            "that would take a window under the floor, or where a window there was resized, " +
            "opened or closed since the hide by anything but awakener's own hides and shows, so " +
            "a width the user set by hand is never taken back. " +
            "Where several docks were hidden at once and come back into the surface's own split, " +
            "in either order, each gets its share of the windows it meets there as they all " +
            "stood before the hides, which the hides record on the docks too, so it holds after " +
            "the last hide has collapsed the split (#272). " +
            "Otherwise wm.dock.size_ppt reaches only a dock's first placement, " +
            "and a dock resized by hand comes back at that width. CONFIGURED: wm.dock.size_ppt, which sway takes in an " +
            "equal share from every window in the split (from the dock's neighbours alone before " +
            "sway 1.12). With several docks on one surface that " +
            "takes more from the surface on each show than the hide gave it, until it is down to " +
            "sway's 100 px floor.",
    )

    val dockFocusOnMap = Flags.boolean(
        "wm.dock.focus_on_map",
        true,
        "Whether the dock is allowed to hold focus while it maps. Right for a hotkey " +
            "invocation (you are about to type at the agent), wrong for a dock created " +
            "proactively for a surface. It decides only that transient: where focus rests once " +
            "attach returns is wm.focus.resting's, and how the suppression is achieved is " +
            "wm.dock.focus_suppression's.",
    )

    val dockFocusSuppression = Flags.enum(
        "wm.dock.focus_suppression",
        FocusSuppression.REFOCUS_AFTER_MAP,
        "How wm.dock.focus_on_map=false is achieved; read only when that flag is off. " +
            "REFOCUS_AFTER_MAP lets the dock take focus and takes it back before attach " +
            "returns, still holding the tree, so the correction is scoped to the one attach " +
            "that asked for it and nothing outlives it — at the cost of a transient steal, " +
            "measured at 1-2ms across three runs against sway 1.12, with focus resting on the " +
            "application afterwards rather than going back. That correction is part of " +
            "the suppression rather than of resting focus, so it runs whatever " +
            "wm.focus.restore_after_attach says; that flag decides whether the resting-focus " +
            "rule is applied at the end of an attach, not whether a steal is corrected. " +
            "NO_FOCUS_RULE is the previous behaviour and has no steal, but sway has no verb " +
            "that revokes a no_focus rule: it stands for the rest of the compositor session " +
            "over every window the criteria match, and an attach that fails does not take it " +
            "back either — it is named as an exception to that unwind rather than covered by " +
            "it. Under the default " +
            "wm.dock.identity=NEW_NODE those criteria are the app_id every dock shares, so one " +
            "attach under it suppresses focus for every dock afterwards, including docks " +
            "attached while this flag says to focus on map. That half is not fixable here and " +
            "is why REFOCUS_AFTER_MAP is the default; what is fixed is the accumulation, and " +
            "only within one window manager: the memory of which app_ids already carry a rule " +
            "is that manager's, held in process memory and dropped when it sees the session " +
            "end — which with wm.events.enabled off it never does — so at most one rule is issued per app_id per manager rather than one per " +
            "attach. sway has no way to read its rules back, so a fresh process starts with " +
            "nothing and issues another — and awakener-invoke is a fresh process on every " +
            "press, so in the shipped deployment this still adds one rule per attach. " +
            "Combining it with wm.dock.identity=PER_SURFACE_APP_ID is the other " +
            "arrangement whose rule list grows without bound even inside one manager, since " +
            "every attach mints a fresh name for the memory to miss.",
    )

    val dockIdentity = Flags.enum(
        "wm.dock.identity",
        DockIdentity.NEW_NODE,
        "How attach tells the dock it just spawned from the docks already standing. Every dock " +
            "is the same panel program and so reports the same app_id, which is no identifier " +
            "at all. NEW_NODE snapshots the windows under that app_id and takes the one that " +
            "appears next: it asks nothing of the dock program, but it trusts the shared name " +
            "for the length of the wait, so any other window reporting it that maps first — a " +
            "panel launched by hand, a second copy started outside awakener — is adopted as " +
            "the dock, marked, and killed by the eventual detach while the real dock goes " +
            "unmanaged. A failed attach reaches the same window by a second route: its unwind " +
            "reads the surface's container back against this name to find a dock it never " +
            "identified, so a window under it that maps in there during the attach is killed " +
            "by the unwind instead. PER_SURFACE_APP_ID mints the name per surface — the dock " +
            "app_id and the surface's con_id — which removes the accident rather than the " +
            "forgery: a panel started by hand under the shared name stops answering another " +
            "surface's wait, but the con_id half is in swaymsg -t get_tree for anything holding " +
            "SWAYSOCK and the app_id half is still a string a client declares about itself, so a " +
            "window presenting the minted name is adopted exactly as one presenting the shared " +
            "name is (measured on sway 1.12, #96 — this said 'nothing else can answer the wait', " +
            "which nothing enforces). wm.dock.stood_up_proof is what narrows the consequence of " +
            "either name being answered by a stranger. Where " +
            "wm.dock.focus_suppression=NO_FOCUS_RULE is chosen PER_SURFACE_APP_ID " +
            "additionally scopes that rule to one dock instead of to every dock ever spawned — " +
            "at the cost of requiring the dock command to accept the name, and, in that " +
            "combination only, of one permanent no_focus rule per attach, since sway cannot " +
            "revoke one and a fresh name defeats the memory that would suppress the second.",
    )

    val dockMarkPrefix = Flags.string(
        "wm.dock.mark_prefix",
        "awakener_dock_",
        "Prefix for the sway mark identifying a dock. Docks are real tree nodes, and a dock " +
            "mark — this prefix followed by whatever wm.dock.mark_scheme says, and nothing " +
            "else — is what " +
            "keeps them out of surface enumeration and focus scripting across an awakener " +
            "restart, while sway keeps running. Under the default wm.dock.recognition=" +
            "MARK_OR_TABLE, changing it against a running desktop orphans " +
            "less than it looks and hides more. It orphans only a dock nothing has enumerated " +
            "since this process started: everything else is already in the record — the docks " +
            "this process stood up, and every dock recognised from its old-prefix mark by any " +
            "read, since recognising a dock records it — and a recorded node is never matched " +
            "against the prefix again, so the flip carries it. That last clause is also the " +
            "sharp edge: a genuine window hidden by a prefix-shaped user mark under the old " +
            "value stays hidden under the new one, and removing the mark does not release it " +
            "either. Under MARK_ONLY there is no record to carry anything, so a flip orphans " +
            "every standing dock, as a restart into the new value does under either — and " +
            "awakener-invoke is a restart on every press, so for the shipped hotkey every flip " +
            "is one. Moving " +
            "the prefix is a restart with no docks standing, not a flip.",
        PLAIN_NAME,
    )

    val dockMarkScheme = Flags.enum(
        "wm.dock.mark_scheme",
        DockMarkScheme.DOCK_SURFACE_AND_NONCE,
        "What a dock's mark says after the prefix. DOCK_SURFACE_AND_NONCE writes " +
            "<dockCon_id>_for_<surfaceCon_id>_<16 hex digits>, recognised only on the node whose " +
            "con_id it names and only when the trailing field is nonce-shaped. The nonce is " +
            "checked by shape and never by value: the process that reads a mark is routinely a " +
            "later awakener that never saw it written — that is what a mark is for — so a check " +
            "against a remembered value would strand every standing dock on every restart. What " +
            "the shape buys is that nobody arrives at one by accident. What it does not buy is " +
            "forgery resistance, and nothing can: sway sets a mark through RUN_COMMAND on the " +
            "socket swaymsg speaks, with the same parser, so every mark awakener can write a " +
            "hand can write too — measured on sway 1.12, where a hand-run swaymsg wrote a full " +
            "nonce-shaped mark and read it back verbatim, and where marks round-trip unchanged " +
            "to at least 16384 characters. A nonce copied out of `swaymsg -t get_tree` onto " +
            "another window is therefore still a dock mark, and that window is still destroyed " +
            "by the sweep when the con_id after _for_ closes; wm.dock.reap_evidence=STOOD_UP is " +
            "what closes that, at its own stated price. DOCK_AND_SURFACE is the previous " +
            "<dockCon_id>_for_<surfaceCon_id> without the nonce. It keeps the two properties " +
            "that make a mark per-dock and self-checking — a sway mark identifier is globally " +
            "unique, so a mark naming only the surface is a name two docks of one surface both " +
            "want and the second attach silently unmarked the first (#14); and a mark naming the " +
            "node it sits on cannot be a dock mark anywhere else (#15) — and its price is the " +
            "shape a user reaches without meaning to: this prefix, the marked window's own " +
            "con_id, _for_, and any con_id at all is a dock mark, and the sweep destroys that " +
            "window when the con_id after _for_ closes (#35, measured on sway 1.12). SURFACE is " +
            "the original <surfaceCon_id> and is worse again: under it this prefix plus any live " +
            "con_id is a dock mark on whatever window wears it, so a user's own " +
            "'awakener_dock_7' hides that window and the sweep destroys it when node 7 closes, " +
            "which is what #15 is. Both older values are here because a downgrade is the whole " +
            "of the recovery if an upgrade lands while docks are standing, and each is worth its " +
            "price only in a session with no marks under this prefix that awakener did not " +
            "write. This decides reading and writing together, so a dock marked under another " +
            "value is stranded unless something already holds it: its mark stops being " +
            "recognised, it becomes a bindable surface a hotkey will " +
            "mint an agent for, and the mark is reported through the manager's unrecognised " +
            "dock marks rather than passed over. What holds one is the record " +
            "wm.dock.recognition=MARK_OR_TABLE keeps, exactly as wm.dock.mark_prefix states for " +
            "that flag: under that default a flip against a live desktop carries every dock this " +
            "process stood up or recognised at any read before the flip, and strands only the " +
            "rest — though a carried dock that was adopted is then reaped only under " +
            "wm.dock.reap_evidence=RECOGNITION, since its mark no longer counts as one. An " +
            "upgrade is a new process with an empty record, so it strands every dock standing " +
            "under the old value, and so does any flip under MARK_ONLY — and so does any flip " +
            "under awakener-invoke, which is a new process on every press and so has recorded " +
            "nothing from before it. A stranded dock is " +
            "never reaped and no scheme " +
            "reads another scheme's mark as a dock mark, so that costs a leak and never a kill: " +
            "close the stranded panels by hand, or flip to the value they were marked under, " +
            "close them, and flip back. Move it with no docks standing.",
    )

    val dockRecognition = Flags.enum(
        "wm.dock.recognition",
        DockRecognition.MARK_OR_TABLE,
        "What identifies a node as a dock. The mark lands one IPC round trip after the window " +
            "maps, so under MARK_ONLY there is a moment in every attach when enumeration " +
            "reports the agent panel as an ordinary bindable surface — and a hotkey acting on " +
            "that answer mints an agent for the panel and writes it to the durable registry. " +
            "MARK_OR_TABLE also counts awakener's own record of the docks it stood up, which " +
            "covers the panel from the moment it maps; the two sources are each reliable in one " +
            "direction only, the record being ahead of the mark during an attach and the mark " +
            "outliving an awakener restart the record cannot. Recognising a dock by its mark " +
            "adds it to the record, so a dock adopted after a restart stays recognised even " +
            "once something takes that mark off it — a hand-run unmark, or, under " +
            "wm.dock.mark_scheme=SURFACE, a second attach on the same surface (#14). Nothing " +
            "withdraws that record short of the compositor session ending, which discards all " +
            "of it when wm.events.enabled is on to observe the end, so under MARK_OR_TABLE a node that carried a dock mark of " +
            "its own at any single read is a dock for the life of the process — or of the " +
            "session, if that ends first and events are on — whatever its marks say afterwards. MARK_ONLY is the " +
            "previous behaviour and the debuggable one — the " +
            "whole truth is then in `swaymsg -t get_tree` with nothing held in process memory " +
            "— and it is the lever to reach for if the record is ever suspected of hiding a " +
            "real window, being the only thing that releases one live. It also stops a pending " +
            "attach's reservation from suppressing anything, for the same reason, which makes " +
            "wm.dock.pending_suppression a no-op under it. The record is " +
            "never written to disk and holds no agent, so nothing this flag decides can change " +
            "which agent a surface is bound to: that is the registry's, keyed on what outlives " +
            "the window. What it does decide is which windows are enumerable, and under " +
            "wm.resolve.key_source=ENUMERATION that reaches resolve too — see that flag, which " +
            "defaults to keeping the record out of resolve's path entirely.",
    )

    val dockPendingSuppression = Flags.boolean(
        "wm.dock.pending_suppression",
        true,
        "Keep windows reporting the dock's app_id out of surface enumeration while an attach " +
            "for that app_id is in flight. A con_id does not exist until the dock maps, so the " +
            "record of a dock cannot be made before that and, without this, enumeration can " +
            "still read the tree in the gap between the map and the record. The app_id is the " +
            "only predicate that exists before the window does. Off is the previous behaviour, " +
            "with no over-suppression at all. On costs that under wm.dock.identity=NEW_NODE, " +
            "where every dock reports the same name, a further window under it is hidden for " +
            "the rest of the attach — narrower than it sounds, since the first such window is " +
            "the one attach adopts as its dock either way, but real. The asymmetry is " +
            "deliberate: a surface briefly missing costs a hotkey that says 'no such surface' " +
            "for a moment, while a dock briefly present costs a minted agent and a durable " +
            "registry write for the panel. Under PER_SURFACE_APP_ID the suppression is exact. " +
            "This decides only whether a reservation is filed; nothing decides whether one is " +
            "cleared, which is unconditional. Under wm.dock.recognition=MARK_ONLY a filed " +
            "reservation is never consulted, so this has no effect there and enumeration has " +
            "the map-to-mark gap whichever way it is set.",
    )

    val reapEvidence = Flags.enum(
        "wm.dock.reap_evidence",
        ReapEvidence.CURRENT,
        "What the orphan sweep must see before it kills a node it believes is a dock. " +
            "Recognising a dock by its mark records it, and that record is never withdrawn, so " +
            "recognition outlives the mark that produced it. A genuine window carrying a user's " +
            "own mark that happens to be shaped exactly like that window's dock mark (#15's " +
            "residual) is therefore hidden from enumeration for the life of the process, or " +
            "until the compositor session ends if wm.events.enabled is on to see it end, even " +
            "after the mark is removed. Being hidden is recoverable — " +
            "wm.dock.recognition=MARK_ONLY, " +
            "or an awakener restart — and being killed is not, so CURRENT will not reap on that " +
            "latched recognition alone: it kills only a node carrying a dock mark at the moment " +
            "of the sweep, or one this process recorded when it stood the dock up itself. That " +
            "bounds the latch and not the mark, and it is worth being exact about which: while " +
            "that user's mark is still on the window it is precisely the evidence CURRENT asks " +
            "for, so CURRENT reaps on it and the window is destroyed. Removing the mark is what " +
            "this flag makes survivable. See wm.dock.mark_scheme, which is where that residual " +
            "and its cost are stated. What " +
            "that costs is the case with neither — a dock adopted after a restart whose mark " +
            "something has since taken off it, which stays out of enumeration but is left " +
            "standing when its surface closes, to be closed by hand. Under the default " +
            "wm.dock.mark_scheme that needs a hand-run unmark; under SURFACE a second attach on " +
            "the same surface does it (#14). RECOGNITION reaps " +
            "everything enumeration calls a dock, which closes that gap at the price of the " +
            "user's window. STOOD_UP goes the other way and is the only value under which no " +
            "mark can cost a window at all: it reaps a node only on an entry this process wrote " +
            "when it stood that dock up, which is evidence held in awakener's own memory rather " +
            "than in a namespace the desktop writes into. Every mark sway holds is writable from " +
            "swaymsg, measured on 1.12, so this is the only thing that makes a forged mark " +
            "harmless rather than merely unlikely. How much that is worth is " +
            "wm.dock.stood_up_proof's to decide and not this flag's: attach identifies the dock " +
            "it spawned by an app_id the window's own client declares, so under " +
            "wm.dock.stood_up_proof=NONE a window awakener never spawned earns the entry this " +
            "value reaps on, with no mark forged at all (#96). The default there is what makes " +
            "the sentence above true. Its price is what the mark is for: a dock " +
            "that outlived an awakener restart is adopted from its mark and was never stood up " +
            "by this process, so it is never reaped — its panel stands when its surface closes " +
            "and has to be closed by hand. That is a leaked panel against a destroyed window, " +
            "and CURRENT stays the default because the default wm.dock.mark_scheme already makes " +
            "the destroyed window need a mark nobody writes by accident. Under " +
            "wm.dock.recognition=MARK_ONLY there is no record and so no latch: everything the " +
            "sweep calls a dock is carrying a dock mark at that moment, which CURRENT accepts, " +
            "so CURRENT and RECOGNITION reap exactly the same nodes there and only STOOD_UP " +
            "differs.",
    )

    val stoodUpProof = Flags.enum(
        "wm.dock.stood_up_proof",
        StoodUpProof.TOKEN_OR_ADOPTED,
        "What attach requires of the window that answered its wait before recording it as one " +
            "this process stood up. That record is read by exactly one thing — " +
            "wm.dock.reap_evidence — and what it is read for is a kill. attach finds its dock by " +
            "app_id, which a window's own client declares about itself, so under NONE a window " +
            "awakener never spawned is adopted as the dock, marked, moved into the surface's tab " +
            "and recorded as stood up, with no mark forged and nothing guessed; that is the " +
            "behaviour before #96 and it is what made wm.dock.reap_evidence=STOOD_UP weaker than " +
            "it reads. The other two values put a per-attach token into the environment of the " +
            "process sway execs and check it against /proc/<pid>/environ of the window that " +
            "answered. Three fields and three different writers: app_id is the client's own " +
            "claim about itself; pid is what the kernel told sway about the peer on the Wayland " +
            "socket, so a client cannot present another process's; the token is in that " +
            "process's environment, so a forgery has to read it out of /proc and map a window " +
            "before the real dock does. What that buys is the accident, not the forgery — the " +
            "same standard wm.dock.mark_scheme states for marks, and for the same reason: " +
            "/proc and SWAYSOCK are readable by the same user, and a process running as that " +
            "user can already drive swaymsg. TOKEN_OR_ADOPTED is the default and lets the token " +
            "decide the origin rather than the identification: a window that cannot prove it is " +
            "still docked, marked and torn down by its handle exactly as before, and still " +
            "reaped on its mark under wm.dock.reap_evidence=CURRENT, but it is recorded ADOPTED " +
            "rather than STOOD_UP. It therefore cannot fail an attach that would otherwise have " +
            "succeeded — a dock program that scrubs its environment loses only being reaped " +
            "under STOOD_UP, which is a leaked panel and the direction this flag family already " +
            "errs in. TOKEN_REQUIRED makes the wait itself pass over a window that cannot prove " +
            "the token, so an interloper is never adopted and the attach goes on waiting for the " +
            "dock it exec'd — the strongest value and the one that can fail, since a dock " +
            "command that does not pass its environment through to the process owning the " +
            "surface then expires on wm.wait.map_ms and unwinds every time.",
    )

    val orphanPolicy = Flags.enum(
        "wm.dock.orphan_policy",
        OrphanPolicy.CLOSE,
        "What the orphan sweep does with a dock whose surface has closed. sway leaves the " +
            "dock standing in the split container, so without action it becomes an orphaned " +
            "panel. This decides what a sweep does, not when one runs: under awakener-invoke, " +
            "which is one-shot, a sweep runs at the start of each press " +
            "(invoke.sweep_first) and on `awakener-invoke reap`, so a dock stands from its " +
            "surface's close until the next of those. LEAVE makes every sweep a no-op.",
    )

    val normalizeContainerOnDetach = Flags.boolean(
        "wm.dock.normalize_container_on_detach",
        true,
        "Collapse the split container once the dock leaves. sway does not remove single-child " +
            "split containers, and a leftover one silently swallows the next window opened.",
    )

    val splitOwnership = Flags.enum(
        "wm.dock.split_ownership",
        SplitOwnership.MARKED,
        "Which split containers awakener treats as its own (#248). MARKED: only a split an " +
            "attach or a show made, which carries a hidden '_awakener_split_<newest>_<nonce>' " +
            "mark set in the same sway message that makes it, and counts only on a container " +
            "younger than the newest one that message's tree read had seen; a detach, a hide, a failed attach's " +
            "unwind and a second dock act on that split and nothing else, and its flatten stops at it rather than walking on " +
            "into the containers above. A container that predates the dock is never collapsed, " +
            "re-laid, named or shared, whatever it holds — a surface the user put alone in a " +
            "split of their own gets a split of awakener's inside it. SHAPE: any split of the " +
            "right shape, as before #248, which flattens a user's split holding only the " +
            "surface and its dock, and collapses a whole chain of single-child splits above " +
            "the surface. MARKED by default because the two cannot be told apart by shape, and " +
            "a split wrongly left standing costs one container while one wrongly flattened " +
            "destroys layout the user built. What MARKED costs: a split made by a build before " +
            "#248 carries no mark, so detaching a dock that build attached leaves the surface " +
            "alone in that split, and a chain #171 left behind stays until it is flattened by " +
            "hand or once under SHAPE.",
    )

    val shareDockSplit = Flags.boolean(
        "wm.dock.share_split",
        true,
        "Stand a second dock for one surface inside the split its first dock already shares " +
            "with it, rather than splitting the surface again. Off restores the old shape, " +
            "where each further dock wraps the surface in a split of its own beside the one " +
            "before: closing those docks by hand leaves every wrapper behind with one child, so " +
            "the nesting grows by a level each time it happens and nothing between presses " +
            "takes it back (#171). Only a split whose other children are all this surface's " +
            "docks is shared; a split the surface shares with any other window is split again, " +
            "as before.",
    )

    val flattenOnHide = Flags.boolean(
        "wm.dock.flatten_on_hide",
        true,
        "Collapse the split container when a dock is hidden, and split the surface again when " +
            "it is shown. A hide moves the dock to the scratchpad and sway leaves the surface " +
            "alone in the split attach made, so with this off every window opened in that tab " +
            "while the dock is hidden lands beside the surface instead of in a tab of its own " +
            "(#187). Only a split holding nothing but the surface is collapsed: one that has " +
            "already taken in another window is left as it is, since collapsing it is refused " +
            "and moving that window out is not this flag's call. Off restores the old shape, " +
            "where the split stands for as long as the dock is hidden. It does not cover a " +
            "window opened while the dock is visible: sway places a new window beside the " +
            "focused one, which is the surface or the dock, and both are inside the split. A " +
            "floating surface's split is wm.dock.flatten_floating_on_hide's, not this flag's.",
    )

    val floatingSurface = Flags.enum(
        "wm.dock.floating_surface",
        FloatingSurface.SPLIT,
        "What an attach does with a floating surface (#253). SPLIT: the dock stands inside a " +
            "floating split with the surface, on the rectangle the surface had, so dragging the " +
            "window moves both; the dock is moved in beside the surface by mark once it maps, " +
            "whichever window was focused then, and a detach collapses the split so the surface " +
            "floats alone where it was. REFUSE: the attach fails with a message saying the " +
            "surface is floating, before anything in the tree is touched — for a desktop where " +
            "a floating window is a transient one no panel should be bound to.",
    )

    val fullscreenSurface = Flags.enum(
        "wm.dock.fullscreen_surface",
        FullscreenSurface.DOCK_TILED,
        "What an attach does with a fullscreen surface (#253). sway moves the fullscreen state " +
            "onto the split attach makes around a fullscreen window, so the surface and its " +
            "panel fill the output together, and the detach's collapse hands it back to the " +
            "surface. DOCK_TILED: dock beside a tiled fullscreen surface, which round-trips " +
            "exactly, and refuse a floating one before anything is touched — measured on " +
            "headless sway 1.12, a floating fullscreen window that has been through one attach " +
            "and detach leaves fullscreen at the output's size rather than the floating " +
            "rectangle it had before it went fullscreen, since sway's saved rectangle went to " +
            "the split. DOCK: dock beside either, accepting that loss. REFUSE: refuse every " +
            "fullscreen surface, saying so.",
    )

    val floatingDetachSettleMs = Flags.long(
        "wm.dock.floating_detach_settle_ms",
        300,
        "How long a detach watches a floating surface once it has collapsed the floating split " +
            "around it (#253), and puts its size back if the client reverts it to the narrower " +
            "size it had beside the dock. The collapse makes the surface a floating window of its " +
            "own, and sway resizes a floating window to whatever its client next commits: a " +
            "client that had not yet committed the in-split size commits it after the collapse, " +
            "and the window keeps the dock's share of its width lost. Measured on headless sway " +
            "1.12 with foot at scale 1.5: lost in 11 of 25 runs of five-cycle floating detach " +
            "tests with no watch, in none with it. Only that revert is corrected — a window still " +
            "where the split was, at its height and at a width attach or show gave it beside the " +
            "dock (the even split, or what the dock's share leaves), grown back to the split's " +
            "width from its right edge so that it is never moved; " +
            "any other change to the window is the user's and ends the watch at once. The watch " +
            "runs after the detach has let go of the tree lock, re-reads the window under the " +
            "lock before each correction and makes none if a press has docked it since (#258), " +
            "and restarts after each of at most 3 corrections. Known limit: a user who resizes " +
            "the window in place to exactly one of those widths within the watch is " +
            "\"corrected\" too — sway reports no resize event and nothing over IPC tells a " +
            "seat's resize from a client's commit. Zero skips it.",
        requires = Flags.within(0L..5_000L),
    )

    val flattenFloatingOnHide = Flags.boolean(
        "wm.dock.flatten_floating_on_hide",
        false,
        "wm.dock.flatten_on_hide for a floating surface (#229): collapse the floating split " +
            "attach made around it when its dock is hidden, so it floats alone on the split's " +
            "rectangle. Off by default because the collapse makes the surface a floating window " +
            "of its own, and sway resizes a floating window to whatever its client next " +
            "commits: a client that has not yet committed the narrower size the split gave it " +
            "commits it after the collapse, and the window keeps the dock's share of its width " +
            "lost for good. Measured on headless sway 1.12 with foot at scale 1.5, a hide " +
            "following straight on from an attach lost it in 4 runs of 5. Off keeps the split " +
            "for as long as the dock is hidden, and the surface stays a tiled child of it whose " +
            "size no commit can change; the cost is #187's, a window opened while the surface " +
            "is focused maps inside the floating split beside it.",
    )

    val evictOnHide = Flags.boolean(
        "wm.dock.evict_on_hide",
        false,
        "On a hide, move every window sharing the dock's split that is neither the surface nor " +
            "its dock out of that split first, so each becomes a sibling of the dock's split " +
            "(#187) — a tab of its own when that split is a tab, as it is unless the surface was " +
            "already inside a split of the user's, in which case the window joins that split. " +
            "sway places a new window beside the focused one, and while the dock is visible the " +
            "focused one is the surface or the dock, both inside the split attach made — so a " +
            "window opened then shares the tab with them, and wm.dock.flatten_on_hide cannot " +
            "collapse a split that holds it. The windows land directly after the dock's split, " +
            "in the order they had inside it, or directly before it when the next sibling is a " +
            "container of its own — sway would move the window into that container — and they " +
            "are left where they are for that press when containers stand on both sides. Focus " +
            "is left where it was. Only the " +
            "split the visible dock sits in is touched, and only when the surface sits in it " +
            "too, so a split awakener did not make is never emptied. It runs on the hide press " +
            "and nowhere else: a show finds the dock in the scratchpad, where nothing identifies " +
            "which split above the surface, if any, is one attach made. Off, the default, " +
            "leaves such a window where sway put it, beside the dock, which is visible on " +
            "screen from the moment it lands; on moves windows a user may have put there on " +
            "purpose.",
    )

    val evictOnDetach = Flags.boolean(
        "wm.dock.evict_on_detach",
        false,
        "On a detach of a visible dock, move every window sharing the dock's split that is " +
            "neither the surface nor one of its docks out of that split first, exactly as " +
            "wm.dock.evict_on_hide does on a hide, so the split is down to the surface and the " +
            "detach collapses it back to the shape the attach found (#256). Off, the default, " +
            "leaves such a window where it is: a split that holds a window of the user's is " +
            "theirs from then on, so the detach takes only the dock out of it and takes " +
            "awakener's mark off it, and it is never collapsed, re-laid or shared later. A " +
            "hide does the same to the split it leaves. A window gets into the dock's split by " +
            "being opened while the surface or the dock is focused, or by being moved there. " +
            "Where no side of the split can take a window without moving it into another " +
            "container, nothing moves and the split is left to the user as with this off. A " +
            "dock detached while hidden has no split of its own to empty and is not covered, " +
            "and neither is a floating surface: its split is a floating window of its own, " +
            "and eviction moves nothing out of one. Every dock of the surface stays where it " +
            "is, so a second dock sharing the split (wm.dock.share_split) is never evicted.",
    )

    val unwindFailedAttach = Flags.boolean(
        "wm.dock.unwind_failed_attach",
        true,
        "Take back what an attach put into the tree when it cannot finish. attach splits the " +
            "tab before it spawns anything, so without this a failure leaves the surface " +
            "wrapped in a single-child split container — which sway does not collapse and " +
            "which silently swallows the next window opened in that tab — plus, if the failure " +
            "came after the dock mapped, a panel window nothing holds a handle to. Off leaves " +
            "both standing, for the same reason wm.dock.orphan_policy=LEAVE exists: when " +
            "diagnosing, tree damage you can see beats tree damage that was tidied away. It " +
            "covers the tree and only the tree — awakener's own record of the dock and of the " +
            "attach's reservation is cleared on both paths whatever this says, since a leaked " +
            "reservation is invisible in `swaymsg -t get_tree` while hiding every window under " +
            "the dock's app_id until its deadline — wm.wait.reservation_grace_ms, 5s by " +
            "default. Two things it does not reach " +
            "either: a no_focus rule, which sway cannot revoke, and the dock program itself, " +
            "which is already exec'd by the time anything can fail — a dock that maps after " +
            "the unwind has finished stands as an unowned panel. A repair collector exists now " +
            "and does not reach that panel: it carries no mark and is in no table, so the sweep " +
            "does not see it as a dock. What is missing is the claim the design note specifies, " +
            "which attach does not file and nothing reads (#32).",
    )

    val wedgedDockFailsDetach = Flags.boolean(
        "wm.dock.wedged_dock_fails_detach",
        true,
        "Treat a dock still in the tree when the window wait runs out as a failed detach rather " +
            "than a completed one. sway acknowledges a kill once it has asked the client to " +
            "close, so a panel whose process is wedged never unmaps and the wait simply expires " +
            "— and a detach that returns anyway reports a repair it has not made, which is what " +
            "lets the next orphan sweep find the same dock and kill it again. On by default so " +
            "the failure reaches the sweep's aggregate instead of being the one teardown " +
            "failure nothing can see; on also keeps the surface's durable binding, since the " +
            "raise happens before the unbind and forgetting a binding whose panel is still on " +
            "screen strands it. Turn it off where a real panel program is legitimately slower " +
            "to exit than the wait, so the dock comes down a moment later and the failure is " +
            "noise — at the cost of that dock being invisible to the sweep that left it.",
    )

    val forgetBindingOnDetach = Flags.boolean(
        "wm.dock.forget_binding_on_detach",
        false,
        "Drop the surface's durable binding when its dock is torn down. Off by default because " +
            "the design's memory model says the written-down residue outlives the window — " +
            "closing a panel is not the user saying they want a different agent. Turn it on to " +
            "make a dock's lifetime the agent's lifetime.",
    )

    val detachResidueFailure = Flags.enum(
        "wm.dock.detach_residue_failure",
        DetachResidueFailure.REPORT,
        "What a detach does when wm.dock.forget_binding_on_detach dropped the binding and the " +
            "residue disposal registry.binding.forget_residue asked for did not happen. REPORT " +
            "records it on the manager's residueDisposalFailures and returns normally, which is " +
            "the default because the detach and the forget both succeeded — failing the call " +
            "would name the half that worked. RAISE records it and then fails the detach, for a " +
            "deployment where forget_residue=DELETE means the model must actually be gone. " +
            "Unreachable at default flags: forget_binding_on_detach is off and forget_residue " +
            "is KEEP, which disposes of nothing and cannot fail.",
    )

    val restingFocus = Flags.enum(
        "wm.focus.resting",
        RestingFocus.APP,
        "Which child of the tab is left focused after dock interaction. sway remembers this " +
            "per container and it decides where a later tab switch lands.",
    )

    val restoreFocusAfterAttach = Flags.boolean(
        "wm.focus.restore_after_attach",
        true,
        "Apply the resting-focus rule at the end of attach, so the very first tab switch " +
            "after attaching already behaves.",
    )

    val dockFocusOnShow = Flags.boolean(
        "wm.dock.focus_on_show",
        true,
        "Whether restoring a hidden dock leaves it focused, before the resting-focus rule is " +
            "applied. The mirror of wm.dock.focus_on_map for the other way a dock arrives on " +
            "screen, and it is true for the same reason: a press that brings the panel back is a " +
            "press aimed at the agent in it. Where focus finally rests is still " +
            "wm.focus.restore_after_show's and wm.focus.resting's, so at the shipped defaults " +
            "this decides a transient, exactly as focus_on_map does.",
    )

    val restoreFocusAfterShow = Flags.boolean(
        "wm.focus.restore_after_show",
        true,
        "Apply the resting-focus rule at the end of a restore, so a dock that has been hidden " +
            "and brought back leaves the tab resting where wm.focus.resting says — the same " +
            "thing wm.focus.restore_after_attach does for an attach. Off leaves the tab resting " +
            "wherever wm.dock.focus_on_show put it, which for a dock is the hazard the resting " +
            "rule exists for: the next switch into this tab types at the agent.",
    )

    val sweepOnClose = Flags.boolean(
        "wm.repair.sweep_on_close",
        true,
        "Sweep for orphaned docks when the compositor reports a window closing, for as long " +
            "as the process that owns the window manager is running. sway leaves a dock standing " +
            "when the surface it shares a tab with dies, and the close event is the moment that " +
            "happens — but only a process alive at that moment hears it. awakener-invoke is " +
            "one-shot and holds the attach lock for its whole press, so in the shipped " +
            "deployment this collector is never listening when a user closes a window; what " +
            "repairs those docks there is invoke.sweep_first on the next press, or " +
            "`awakener-invoke reap`. Off stops a long-lived process sweeping on close, to drive " +
            "repair by hand or to leave the tree damage visible while diagnosing without also " +
            "giving up the session boundary — the collector still watches for the compositor " +
            "going away either way. Nothing is swept on a timer: this reacts to an event or it " +
            "does not run. With wm.events.enabled off there is no collector and no close event, " +
            "so this has no effect and nothing watches for the session ending either.",
    )

    val sweepFailure = Flags.enum(
        "wm.repair.sweep_failure",
        SweepFailure.CONTINUE,
        "What a sweep that raises does to the collector driving it. A sweep already isolates " +
            "each dock and raises an aggregate naming the ones that would not come down, so by " +
            "the time this decides anything the repair has been attempted on every orphan. " +
            "CONTINUE records the failure and keeps collecting, because the collector is the only " +
            "thing that will sweep the *next* orphan and one wedged panel is a poor reason to " +
            "stop repairing the desktop — the same argument that made the sweep isolate docks " +
            "from each other, one level up. STOP lets the failure out of the collector, which " +
            "ends the collection and its event subscription: louder, and reasonable if a failing " +
            "sweep is treated as a defect to be looked at rather than a wedged panel to be lived " +
            "with. Under STOP nothing repairs anything afterwards, and nothing restarts the " +
            "collector. Either way the failure is reported through the manager's repair status, " +
            "and under STOP wm.repair.collector_failure decides where the exception itself goes. " +
            "Unreachable with wm.events.enabled off, which leaves no collector to drive a sweep.",
    )

    val collectorFailure = Flags.enum(
        "wm.repair.collector_failure",
        CollectorFailure.REPORT,
        "Where a repair collector's failure goes when it is not the compositor session ending. " +
            "The collector is started by the manager's constructor on the scope the caller " +
            "handed it, so a failure that simply escaped would land in that scope — cancelling " +
            "the caller's unrelated coroutines, since an ordinary Job() scope is not a " +
            "supervisor — and reach nothing that was asking about repair. The three ordinary " +
            "ways to get here are the IPC connect raising because sway is not up or SWAYSOCK is " +
            "stale, sway refusing the event subscription, and an event payload that will not " +
            "parse. REPORT records it on the manager's repair status and ends the collection " +
            "there: the caller keeps its scope, and this manager stops repairing — which it did " +
            "either way, since the subscription behind the collector is gone and nothing " +
            "reconnects it. PROPAGATE records it and rethrows, so the failure reaches the scope: " +
            "louder, and reasonable if a manager that has stopped repairing should take the " +
            "process with it, but a scope that gets this must tolerate a child failing. Neither " +
            "restarts the collector, and under both the session boundary now passes unobserved, " +
            "so the dock table is no longer discarded when the compositor goes away. " +
            "wm.session.reconnect does not rescue this either, and deliberately: it restarts a " +
            "collector that ended at the *boundary*, where a successor connection is exactly the " +
            "missing thing, and none of these three failures — a connect that raised, a " +
            "subscription sway refused, a payload that will not parse — is one a fresh " +
            "connection is known to fix. Reconnecting on them would be a retry loop wearing " +
            "another name. Unreachable with wm.events.enabled off: the collector then finds its " +
            "change stream already closed and returns without opening a connection, so there " +
            "is nothing to fail.",
    )

    val resolveKeySource = Flags.enum(
        "wm.resolve.key_source",
        ResolveKeySource.TREE,
        "Where resolve gets the durable key it looks a binding up by. Either way the answer " +
            "comes from :registry — the dock table holds no agent — so this cannot change which " +
            "agent a bound surface has. What it changes is which windows resolve will answer " +
            "for. TREE reads the node out of get_tree and derives the key from it, so resolve's " +
            "whole path is one tree read and one registry lookup and the session-scoped dock " +
            "table is not reachable from it at all: a window is looked up by what outlives it, " +
            "which is the property the registry exists for, and the design note's tripwire — " +
            "'if the table ever appears in resolve's path, the durability story has rotted' — " +
            "becomes a check somebody can run rather than a promise. ENUMERATION is the previous " +
            "behaviour: the key comes from surfaces(), which filters out docks and the windows " +
            "an in-flight attach has reserved, so anything the table is hiding resolves as a " +
            "Drab however durably it is bound — a surface hidden by a latched recognition (see " +
            "wm.dock.reap_evidence) or by a reservation under a shared dock app_id then reads as " +
            "unbound, and a caller acting on that mints a second agent for a surface that " +
            "already has one. Its one property TREE does not have is that resolve answers " +
            "nothing for a dock: under TREE a dock is an ordinary node and resolves to whatever " +
            "the registry holds under the key its app_id gives, which is nothing unless " +
            "something bound that key. Callers get their surface ids from surfaces(), which " +
            "excludes docks under both values.",
    )

    val mapWaitMs = Flags.long(
        "wm.wait.map_ms",
        5_000,
        "How long attach waits for the dock window to appear before failing and unwinding. " +
            "sway acknowledges an exec with nothing that says whether the program will ever " +
            "map, so this deadline is the whole of what bounds an attach. Previously one " +
            "hard-coded 5s shared with two unrelated waits, which is why it is here: a real " +
            "panel program slower to start than 5s could not be accommodated without a rebuild. " +
            "Raising it lengthens the tree lock an attach holds, since the wait happens inside " +
            "it, so every other attach and detach queues behind the slowest dock. Lowering it " +
            "risks the case the unwind exists for — a dock that maps just after the deadline, " +
            "which is then a window the attach spawned and did not identify. Zero fails every " +
            "attach immediately.",
        requires = Flags.atLeast(0L),
    )

    val unmapWaitMs = Flags.long(
        "wm.wait.unmap_ms",
        5_000,
        "How long a kill waits for the window to leave the tree before treating it as wedged. " +
            "sway acknowledges a kill once it has asked the client to close, not when the " +
            "window unmaps, so this is what turns the acknowledgement into a fact. It bounds " +
            "detach, the orphan sweep and an unwind's compensating kill alike, and a detach " +
            "holds the tree lock across it. Its consequence is wm.dock.wedged_dock_fails_detach's " +
            "— expiring is what makes a dock 'still standing' — so shortening it turns a panel " +
            "that is merely slow to exit into a reported failure sooner.",
        requires = Flags.atLeast(0L),
    )

    val reservationGraceMs = Flags.long(
        "wm.wait.reservation_grace_ms",
        5_000,
        "How long an attach's app_id reservation keeps suppressing windows if nothing evicts " +
            "it. attach evicts its own in a finally, which is what normally ends one, so this " +
            "only bounds a reservation whose attach died without running that — a process " +
            "killed mid-attach leaves no other way to clear it, and until this expires a stale " +
            "one hides every window under the dock's app_id. This value is that bound and " +
            "nothing else is, which is why the eviction in attach's finally is unconditional " +
            "rather than left to it. It has to be at or " +
            "above wm.wait.map_ms, and that is a declared constraint rather than advice: a " +
            "grace shorter than the map deadline expires while the attach it belongs to is " +
            "still waiting, which reopens the gap wm.dock.pending_suppression closes — " +
            "enumeration reporting the agent panel as bindable. One constant held that by " +
            "construction until the two were separated, so it is stated here because splitting " +
            "them is what made it violable. Read once, when the reservation is filed.",
        requires = Flags.atLeast(0L),
    )

    /**
     * The pair rule the split created.
     *
     * Neither value is wrong alone — a short grace and a long deadline are each defensible — so
     * this reports rather than degrading either, which is exactly what [Flags.constraint] is
     * for. Keyed on the grace because that is the one a reader should move: lowering the map
     * deadline to match would shorten every attach, which is not what anybody setting a grace
     * meant to do.
     */
    val reservationOutlastsMap = Flags.constraint(
        reservationGraceMs.key,
        "at least wm.wait.map_ms",
    ) { config ->
        val grace = config[reservationGraceMs]
        val map = config[mapWaitMs]
        if (grace >= map) {
            null
        } else {
            "wm.wait.reservation_grace_ms ($grace) is below wm.wait.map_ms ($map), so an " +
                "attach's reservation expires while that attach is still waiting for its dock " +
                "— which hands the agent panel back to surfaces() as a bindable window for the " +
                "rest of the map wait"
        }
    }

    val pollSpinMs = Flags.long(
        "wm.wait.poll_spin_ms",
        250,
        "How long a wait on the tree re-reads it as fast as the socket will answer before " +
            "falling back to wm.wait.poll_interval_ms. attach polls get_tree rather than " +
            "listening for the new event, deliberately, so that it keeps working with " +
            "wm.events.enabled off — but polling with nothing between the reads cost 6,637 to " +
            "11,085 round trips per second against headless sway 1.12, 59% of a compositor core " +
            "and 41% of a client core, so a 5s deadline that expired spent roughly 33,000 round " +
            "trips and 2.9s of compositor CPU to learn that a dock did not appear (#49). " +
            "Spinning is not free of value: the same measurement found it detects a dock about " +
            "10ms sooner than a 25ms poll does — median 16.5ms against 26.1ms over 8 alternated " +
            "trials — and that 10ms is hotkey responsiveness. So the default spins for the " +
            "quarter second in which a dock almost always maps and paces itself afterwards, " +
            "which is where the round trips stop being worth anything. Counted at the socket, a " +
            "5s deadline that expires costs 1,719 tree reads at the stock defaults against about " +
            "27,500 spun. Set it to zero to pace from the first read, or above the wait itself " +
            "to get the old pure spin back exactly — that is the value to use for the previous " +
            "behaviour, rather than a zero interval.",
        requires = Flags.atLeast(0L),
    )

    val pollIntervalMs = Flags.long(
        "wm.wait.poll_interval_ms",
        25,
        "How long a wait on the tree sleeps between reads once wm.wait.poll_spin_ms is up. " +
            "This is what bounds the cost of a wait that is going to expire: at the default it " +
            "is about 40 reads a second instead of the ten thousand a bare spin manages. It is " +
            "also the worst-case latency added to detecting a dock that maps after the spin " +
            "window, which is why the spin exists rather than this being the whole policy. Zero " +
            "does not sleep and is not a yield — kotlinx's delay returns without suspending at " +
            "or below zero — so it does not restore the old busy-poll, it removes the pacing " +
            "and leaves the tree read as the only suspension point in the loop. That is " +
            "marginally more aggressive than the yield the old loop had. Use " +
            "wm.wait.poll_spin_ms above the wait for the previous behaviour exactly.",
        requires = Flags.atLeast(0L),
    )

    val socketPath = Flags.string(
        "wm.ipc.socket_path",
        "",
        "Path to sway's IPC socket. Empty means use SWAYSOCK from the environment. Set, it is " +
            "authoritative: wm.ipc.socket_discovery is not consulted for it, because a path an " +
            "operator typed names the compositor they meant and falling back from it would talk " +
            "to a different one.",
    )

    val socketDiscovery = Flags.boolean(
        "wm.ipc.socket_discovery",
        true,
        "Find sway's socket in XDG_RUNTIME_DIR when SWAYSOCK does not name a reachable one. " +
            "This is what makes wm.session.reconnect mean anything on an ordinary desktop, and " +
            "the reason is that SWAYSOCK cannot be re-read: a process's environment is fixed at " +
            "exec, and with SWAYSOCK unset sway names its socket " +
            "\$XDG_RUNTIME_DIR/sway-ipc.<uid>.<pid>.sock — so the successor session's path " +
            "differs from the dead one's by a pid awakener was never told. Without this a " +
            "long-lived awakener can only ever reconnect where an operator pinned " +
            "wm.ipc.socket_path or where a supervisor re-execs it. Consulted only after the " +
            "named socket fails to connect, so a live desktop's behaviour is unchanged, and only " +
            "over sockets in this user's own runtime directory — it widens what the manager will " +
            "talk to from one path to whichever sway of yours is up, which is the point and is " +
            "worth knowing. Newest first, since that is the successor. Off restores the previous " +
            "behaviour exactly: SWAYSOCK or nothing.",
    )

    val sessionReconnect = Flags.enum(
        "wm.session.reconnect",
        SessionReconnect.ON_DEMAND,
        "Who acquires the successor connection when the compositor session ends under a running " +
            "manager. ON_DEMAND makes it the manager's: the boundary closes the dead connection " +
            "and discards the dock table as it always did, and then the next call that needs the " +
            "compositor — an enumeration, a resolve, an attach — opens a fresh one and restarts " +
            "the repair collector on it. Nothing happens on a schedule and nothing retries in a " +
            "loop: a reconnection is one act in reaction to a caller, which is the design's rule " +
            "about unattended action and is why there is no backoff to configure. So a desktop " +
            "whose sway has restarted repairs itself at the next hotkey press and not before, " +
            "and a manager whose next call arrives before sway is back raises from that call " +
            "rather than reconnecting behind it. What it costs is that a manager now spans " +
            "sessions, which makes every con_id a caller is holding a fact about a session that " +
            "may be over — see wm.session.stale_handles, which is what stops that costing a " +
            "window. NEVER is the previous behaviour: the manager stays broken after the " +
            "boundary, every call against it raises, and the caller retires it with close() and " +
            "builds a successor. That is a coherent design and not a defect — under it a manager " +
            "is one session's, and the overlap two managers over one tree produce cannot arise " +
            "from a restart at all. Neither value restarts a collector that ended for any other " +
            "reason: see wm.repair.collector_failure, none of whose three failures a successor " +
            "connection fixes. With wm.events.enabled off nothing observes the boundary, so " +
            "nothing reconnects under either value.",
    )

    val staleHandles = Flags.enum(
        "wm.session.stale_handles",
        StaleHandle.REFUSE,
        "What a dock handle does once the compositor session its con_ids came from has ended. " +
            "sway allocates con_ids from a counter that restarts with the compositor — measured " +
            "across two sequential sessions under one client, session A's dock id was session " +
            "B's browser — so a handle that outlives its session does not name a dead window, it " +
            "names somebody else's live one. REFUSE fails focus, settleFocus and detach on such " +
            "a handle with the same compositor-agnostic CompositorSessionEnded the change stream " +
            "reports, which tells a caller holding it exactly what it is holding. ACT is the " +
            "previous behaviour and was harmless only because it was unreachable: before " +
            "wm.session.reconnect existed a stale handle could reach nothing but a dead socket, " +
            "so it failed on its own. With a successor connection in place the same call reaches " +
            "a live compositor carrying a dead session's ids, and detach's first act is a kill. " +
            "Turn it on only where the ids are known to still mean what they meant.",
    )

    val closeWaitMs = Flags.long(
        "wm.manager.close_wait_ms",
        5_000,
        "How long close() waits for a retired manager's collector to actually stop. Cancelling " +
            "only *asks*: a collector inside a sweep keeps sweeping until the cancellation " +
            "reaches a suspension point, and a close that returned before then would leave the " +
            "caller building a replacement while the predecessor was still deciding what to " +
            "reap — which is the overlap close() exists to remove, narrowed rather than closed. " +
            "So the default waits, having first closed the command connection so that a " +
            "collector blocked in a socket read is woken rather than waited on. A wait that " +
            "expires raises, because a manager that has been asked to stop and has not is " +
            "precisely the state that must not pass silently. Zero does not wait at all and is " +
            "the previous behaviour — the caller gets the cancellation and no promise about when " +
            "it lands — and is the value to use where a close must not be able to block a hotkey.",
        requires = Flags.atLeast(0L),
    )

    val closeReapsDocks = Flags.boolean(
        "wm.manager.close_reaps_docks",
        false,
        "Tear this manager's docks down when it is closed. Off by default because a mark is " +
            "what a successor adopts a standing dock by: an awakener restart over a live sway is " +
            "the case the marks exist for, and a close that killed every panel would make each " +
            "restart cost the user their agent panels and the residue on screen with them. Off, " +
            "a closed manager leaves the tree exactly as it found it and the docks are adopted " +
            "by whatever comes next, or closed by hand if nothing does. On is for a shutdown " +
            "with nothing coming after it, where a standing panel nothing holds a handle to is a " +
            "leak rather than an inheritance. It tears down every dock in this manager's table, " +
            "adopted ones included, and a teardown that fails is raised once the rest have been " +
            "attempted — the retirement itself still completes, since a wedged panel must not " +
            "leave a collector running.",
    )

    val dockTabTitle = Flags.enum(
        "wm.dock.tab_title",
        TabTitleSource.SURFACE,
        "Who names the tab of the container a dock stands in. Attaching a dock turns the " +
            "surface's leaf into a split container, and sway names a container from its own " +
            "layout description rather than from a window — so the tab that read the page " +
            "title reads H[chromium awakener-dock] the moment an agent is woken (#177). " +
            "SURFACE puts the surface's own title back, via sway's title_format, and re-issues " +
            "it whenever the surface is retitled; it is what the tab showed before the dock " +
            "existed. Two things follow from where the title comes from. It is interpolated by " +
            "awakener rather than by %title, which on a container expands to the synthetic name " +
            "and would reinstate the bug; and it is a string the window's own client chooses, " +
            "so it is escaped into the compositor command — a title carrying a quote and a " +
            "semicolon is otherwise an exec, which was measured rather than supposed. Updates " +
            "ride the change-notification connection, so with wm.events.enabled=false the tab " +
            "keeps whatever the title was when the dock went up; attaching still works, since " +
            "attach polls the tree rather than listening. COMPOSITOR leaves the container " +
            "unnamed and is the behaviour before #177. Either way a detach hands the container " +
            "back to sway's own naming, so a title this manager set never outlives its dock. " +
            "SURFACE is a request rather than a guarantee, because not every sway can carry it: " +
            "1.9 refuses title_format on a container outright ('Only views can have a " +
            "title_format') where 1.12 accepts it. A refusal degrades to COMPOSITOR's behaviour " +
            "for the rest of that window manager's compositor session — a fresh process, which " +
            "every awakener-invoke press is, asks again once — and is reported through " +
            "SwayWindowManager.tabTitleUnsupported; it never fails an attach, because a tab's " +
            "name is cosmetic and the panel standing beside it is not.",
    )

    val dockTabTitleFormat = Flags.string(
        "wm.dock.tab_title.format",
        TabTitle.TITLE_PLACEHOLDER,
        "The tab title of a woken surface, with ${TabTitle.TITLE_PLACEHOLDER} standing for the " +
            "surface's own title. Read only under wm.dock.tab_title=SURFACE. The default is " +
            "the placeholder alone, so a woken tab is indistinguishable from an unwoken one — " +
            "which is what #177 asks for and so what an unconfigured system does. It is a flag " +
            "because the opposite is just as defensible and nobody can be told which they want " +
            "from here: '* ${TabTitle.TITLE_PLACEHOLDER}' or " +
            "'${TabTitle.TITLE_PLACEHOLDER} [agent]' marks which tabs hold a woken agent, at " +
            "the cost of the tab no longer looking like a plain one. sway's own %title and its " +
            "siblings do not expand in here: the whole rendered string is escaped as one " +
            "compositor argument, because the half of it the window supplied has to be. For " +
            "the same reason the format cannot carry Pango markup: every < and & in the " +
            "rendered string is neutralised with a zero-width space, the template's own " +
            "included, so '<b>* ${TabTitle.TITLE_PLACEHOLDER}</b>' shows the angle brackets " +
            "literally rather than bold text. That is what stops a page's title styling or " +
            "hiding the tab strip, and it is applied to the whole result rather than only the " +
            "window's half so that a tab renders the same text whether or not the user's " +
            "font pango: line turns markup on, which awakener cannot read. " +
            "A \" in the format likewise renders with a visible backslash before it. A " +
            "format that never mentions the placeholder is refused rather than accepted — it " +
            "would put one fixed string on every woken tab, which loses more than it could be " +
            "meant to gain.",
        Flags.requires("a format containing ${TabTitle.TITLE_PLACEHOLDER}") {
            it.contains(TabTitle.TITLE_PLACEHOLDER)
        },
    )

    val attachLockScope = Flags.enum(
        "wm.attach.lock_scope",
        AttachLockScope.CROSS_PROCESS,
        "What serialises tree edits against each other. attach identifies its dock as the new " +
            "window that maps after its exec, which only works if no other exec lands in " +
            "between, and every hotkey press is a separate process. CROSS_PROCESS takes an " +
            "exclusive lock on a per-compositor file under \$XDG_RUNTIME_DIR/awakener for each " +
            "tree edit, and awakener-invoke holds it across a whole press (resolve, toggle, bind, " +
            "attach), so a second press on the same surface sees the first one's dock and " +
            "applies invoke.when_animated to it. PROCESS is the behaviour before #199: two " +
            "overlapping presses claim the same dock and nest splits.",
    )

    /**
     * The longest [attachLockWaitMs] may be set to: ten minutes. A bound and not "forever"
     * because the value is converted to a deadline, and an unbounded one (`Long.MAX_VALUE`, the
     * natural spelling of "wait forever") overflowed that conversion and refused after 233ms
     * while claiming to have waited 9.2e18ms. A press queued for ten minutes is a wedged press
     * either way.
     */
    const val MAX_ATTACH_LOCK_WAIT_MS = 600_000L

    /**
     * Sixty seconds, which is the whole span a queued press can legitimately wait behind, under
     * defaults, rounded up. `awakener-invoke` holds the lock across a *whole* press, not just its
     * tree edit, so the bound is the worst a first press can take before it either finishes or
     * fails:
     *
     * - `spanreed list` for `invoke.when_animated=REUSE`, at most twice under
     *   `registry.agent.spanreed_list_form=AUTO` — each run is
     *   `registry.agent.command_timeout_ms` (10s) plus `registry.agent.drain_grace_ms` (1s) per
     *   pipe, so 2 × 12s = 24s;
     * - the mint under `registry.agent.id_source=SPANREED`, one run: 12s;
     * - the attach's map wait, `wm.wait.map_ms`: 5s;
     * - the unwind's kill of a dock that mapped too late, `wm.wait.unmap_ms`: 5s.
     *
     * That is 46s. The rest is IPC and JVM start-up headroom. [attachLockOutlastsPress] reports
     * when the flags it sums are raised past whatever this is set to.
     */
    val attachLockWaitMs = Flags.long(
        "wm.attach.lock_wait_ms",
        60_000,
        "How long a press or tree edit waits for another process's attach lock before failing " +
            "with nothing changed. awakener-invoke holds the lock across a whole press, so the " +
            "default has to outlast the slowest legitimate first press under defaults: up to two " +
            "spanreed list runs (REUSE) and one spanreed mint, each " +
            "registry.agent.command_timeout_ms plus two registry.agent.drain_grace_ms (12s), " +
            "then wm.wait.map_ms and an unwind's wm.wait.unmap_ms (5s each) — 46s, rounded up " +
            "to 60s. A second press behind a first that is merely slow then waits rather than " +
            "failing. Zero makes a second press give up at once rather than queue behind the " +
            "first, which suits a key that auto-repeats.",
        requires = Flags.within(0L..MAX_ATTACH_LOCK_WAIT_MS),
    )

    /**
     * Reports a [attachLockWaitMs] shorter than the press it waits behind can legitimately take.
     * Zero is exempt: it is the deliberate "never queue" setting. Reports rather than degrades,
     * like [reservationOutlastsMap], because neither number is wrong alone.
     */
    val attachLockOutlastsPress = Flags.constraint(
        attachLockWaitMs.key,
        "zero, or at least the longest a press can hold the lock",
    ) { config ->
        val wait = config[attachLockWaitMs]
        val press = attachLockPressBoundMs(config)
        if (wait == 0L || wait >= press) {
            null
        } else {
            "wm.attach.lock_wait_ms ($wait) is below the ${press}ms a press can legitimately " +
                "hold the attach lock under the current flags (two spanreed list runs and a mint " +
                "at registry.agent.command_timeout_ms + 2 × registry.agent.drain_grace_ms each, " +
                "plus wm.wait.map_ms and wm.wait.unmap_ms), so a second press can be refused " +
                "behind a first that is merely slow"
        }
    }

    val attachLockRequired = Flags.boolean(
        "wm.attach.lock_required",
        false,
        "What happens when the attach lock file cannot be created or the filesystem will not " +
            "lock it (as opposed to another process holding it, which is wm.attach.lock_wait_ms). " +
            "Off, the edit goes ahead with only this process's mutex, as it did before #199, and " +
            "the manager reports that through lockDegraded so awakener-invoke can warn. On, it " +
            "fails instead. Off by default for the reason registry.store.lock_required is: " +
            "refusing takes the hotkey down on a live desktop.",
    )

    val eventsEnabled = Flags.boolean(
        "wm.events.enabled",
        true,
        "Subscribe to sway window events. This is the only connection that notices anything " +
            "promptly, so turning it off costs three things rather than one. Orphan handling " +
            "stops, since the sweep is driven by the close event and nothing else drives it. " +
            "Nothing reads a compositor session ending either, so the dock table — whose keys are " +
            "con_ids from a counter that restarts with the compositor — is never discarded, and " +
            "an entry that outlives a sway restart names whatever window holds that id next: " +
            "surfaces() takes no lock and would answer from that stale table against a fresh " +
            "tree, hiding a genuine window. And the command connection learns of the boundary " +
            "only at its next use, which cannot make a command wrong — a reply that arrives " +
            "describes the session that produced it — but is late. Attaching a dock is " +
            "unaffected: it polls the tree rather than listening, deliberately, so it keeps " +
            "working with events off. Nothing reconnects either, for the same reason and not as " +
            "a fourth cost: wm.session.reconnect acquires a successor connection when the " +
            "boundary is *observed*, and with events off it never is.",
    )
}

/**
 * The longest one press can hold the attach lock without anything being wrong: the arithmetic
 * [WmFlags.attachLockWaitMs] documents, read from [config]. Saturating, so flags at their upper
 * bounds report a large number rather than a negative one.
 */
internal fun attachLockPressBoundMs(config: Config): Long {
    val grace = config[RegistryFlags.drainGraceMs]
    val spanreedRun = saturatingAdd(
        config[RegistryFlags.commandTimeoutMs],
        saturatingAdd(grace, grace),
    )
    return listOf(
        spanreedRun,
        spanreedRun,
        spanreedRun,
        config[WmFlags.mapWaitMs],
        config[WmFlags.unmapWaitMs],
    ).fold(0L, ::saturatingAdd)
}

private fun saturatingAdd(a: Long, b: Long): Long {
    val sum = a + b
    return if (((a xor sum) and (b xor sum)) < 0) Long.MAX_VALUE else sum
}
