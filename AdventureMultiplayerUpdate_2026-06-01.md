# Adventure Multiplayer Update
**Date**: June 1, 2026

## Overview
This update adds player-to-player **trading** to Adventure mode multiplayer. Two players on the world map can exchange both **items** and **cards** through a dedicated full-screen trade UI. The feature introduces a new trade protocol (6 event types), server-side routing that can target a single client by slot index, and a two-panel `TradeScene` where each player builds an offer, marks ready, and the server atomically executes the swap once both sides confirm.

## Key Changes

### 1. Trade Protocol — 6 New Event Types (`AdventureNetEvent.java`)
*   **`TRADE_REQUEST`** (Client A → Server → Client B). Payload `int[] { fromSlot, toSlot }`. Player A asks to trade with player B.
*   **`TRADE_RESPONSE`** (Client B → Server → Client A). Payload `int[] { fromSlot, toSlot, 1|0 }`. Accept (1) or decline (0). On accept both open `TradeScene`; on decline a `TRADE_CANCEL` routes back to the initiator.
*   **`TRADE_UPDATE`** (Either → Server → partner). Payload `String[]` where `[0]` = sender slot, `[1..]` = offer entries (`ITEM:name` or `CARD:name|set|collectorNum`). Replaces the sender's full offer.
*   **`TRADE_READY`** (Either → Server → partner). Payload `int[] { slot, 1|0 }`. When the server sees **both** participants ready, it broadcasts `TRADE_COMPLETE`.
*   **`TRADE_CANCEL`** (Either → Server → partner). Payload `Integer slot`. Tears down the session from either side.
*   **`TRADE_COMPLETE`** (Server → both). Payload `String[]` with `FROM:N` / `TO:N` sentinel markers separating the two offers. Each side removes what it offered and adds what it received.

### 2. Single-Client Message Routing (`FServerManager.java`)
*   **Issue**: The server could broadcast to all clients or broadcast-except-one, but had no way to send a message to **one specific client** — which trading requires (a request goes to exactly one target).
*   **Fix**:
    *   Added **`sendToSlot(NetEvent, int slotIndex)`** — iterates `clients.values()`, finds the `RemoteClient` whose `getIndex()` matches, and sends only to it.
    *   Added private **`isTradeEvent(Type)`** helper; the `AdventureProtocolHandler` lambda now dispatches any TRADE_* event to `serverLobby.routeTradeEvent(event)`.

### 3. Server-Side Trade Routing & Atomic Execution (`ServerAdventureLobby.java`)
*   **`routeTradeEvent(AdventureNetEvent)`** — central dispatcher for all TRADE_* events. Tracks the active pair (`tradeFromSlot`, `tradeToSlot`), caches each side's offer (`tradeOffers`), and tracks ready state (`tradeReadySlots`).
*   **Targeting the host (slot 0)**: when an event's target is slot 0, the server fires `session.onTradeEventCallback` (handled by the host's `GameStage`) instead of sending over the wire — the host has no network connection to itself.
*   **`completeTrade()`** — fires when both slots are ready. Builds the compound `TRADE_COMPLETE` payload (`FROM:slot` + offer lines, `TO:slot` + offer lines) and sends it to both participants, then clears trade state.
*   **`cancelTrade()` / `clearTradeState()`** — tear down on cancel/decline and reset `session.tradePartnerSlot`.

### 4. Trade Session State (`AdventureNetSession.java`)
*   Added **`tradePartnerSlot`** (int, -1 when idle) — the slot we're currently trading with; guards against starting a second concurrent trade.
*   Added **`onTradeEventCallback`** (`Consumer<AdventureNetEvent>`) — host-side hook fired on the Netty IO thread for trade events where the host is a participant. Callee posts GDX mutations via `Gdx.app.postRunnable()`.
*   Both cleared in `reset()`.

### 5. Client + Host Event Handlers (`GameStage.java`)
*   **Client path** (`registerClientListener()`): added cases for all 6 TRADE_* events, each posting to the GDX thread and delegating to `TradeScene.instance()` (`showIncomingRequest`, `enterAsTradePeer`, `updatePartnerOffer`, `setPartnerReady`, `onTradeCancelled`, `applyTradeComplete`).
*   **Host path** (`enter()`): wired `session.onTradeEventCallback` with the same switch, so the host (slot 0) handles trade events through the in-process callback rather than the network listener. `applyTradeComplete` is called with `localSlot = 0` on the host.

### 6. Trade UI — `TradeScene.java` (NEW)
*   Full-screen scene (extends `Scene` directly, builds its UI programmatically — no JSON layout) with a **two-panel** layout: "Your Offer" (scrollable items list + scrollable cards list with `[+]`/`[-]` quantity controls) on the left, read-only "Their Offer" on the right, a status line, and **Cancel** / **Ready** buttons.
*   **Offer editing** sends a `TRADE_UPDATE` to the partner on every change. **Ready** toggles `TRADE_READY`. **Cancel** sends `TRADE_CANCEL`.
*   **Incoming requests** show an accept/decline `Dialog` on top of the current scene (no forced scene switch until accepted).
*   **`applyTradeComplete(String[], int localSlot)`** — parses the `FROM:`/`TO:` segments, removes the locally-offered items (`AdventurePlayer.removeItem`) and cards (`CardPool.remove`), adds the received items (`addItem`) and cards (`CardPool.add`), then returns to the previous scene.
*   **Card identity** is serialized as `name|setCode|collectorNumber` and resolved back via `FModel.getMagicDb().getCommonCards().getCard(name, set)` (falls back to name-only lookup).

### 7. Trade Trigger — World Map Button (`WorldStage.java`, `GameHUD.java`)
*   **`GameHUD`**: added a `tradeButton` ("[CYAN]Trade") created in the constructor, shown bottom-right only when multiplayer is active **and** the player is on the world map (hidden inside POIs), positioned in `enter()`.
*   **`WorldStage.initiateTradeWithNearest()`**: finds the nearest remote player within `TRADE_RANGE` (300 world units), pre-seeds `TradeScene` with the partner info, and sends a `TRADE_REQUEST`. Shows a HUD notification if no one is in range or a trade is already active.

## Trade Flow (end to end)
1.  Player A clicks **Trade** on the world map → nearest player B within range gets a `TRADE_REQUEST`.
2.  B sees an accept/decline dialog → `TRADE_RESPONSE`.
3.  On accept, both open `TradeScene`. Each adds items/cards; every change broadcasts `TRADE_UPDATE` so the other sees the live offer.
4.  Each clicks **Ready** → `TRADE_READY`. When the server sees both ready, it sends `TRADE_COMPLETE`.
5.  Each client removes what it offered and adds what it received, then returns to the world map.

## Known Rough Edges
*   Trade is gated to the **world map** (the HUD button hides inside POIs); in-dungeon trading is not yet wired.
*   The range check uses sprite distance on the initiator's side only; there's no server-side proximity validation.
*   No per-entry confirmation that the partner still owns an offered asset at execution time — the server trusts the cached offers. Acceptable for co-op play; would need hardening for adversarial scenarios.

## Files Modified

| File | Change |
| :--- | :--- |
| `forge-gui/src/main/java/forge/gamemodes/net/adventure/AdventureNetEvent.java` | Added 6 TRADE_* event types |
| `forge-gui/src/main/java/forge/gamemodes/net/adventure/AdventureNetSession.java` | Added `tradePartnerSlot`, `onTradeEventCallback`; cleared in `reset()` |
| `forge-gui/src/main/java/forge/gamemodes/net/server/FServerManager.java` | Added `sendToSlot()` and `isTradeEvent()`; dispatch TRADE_* to `routeTradeEvent()` |
| `forge-gui/src/main/java/forge/gamemodes/net/server/ServerAdventureLobby.java` | Added `routeTradeEvent()`, `completeTrade()`, `cancelTrade()`, `clearTradeState()`, `partnerOf()` and trade-pair state |
| `forge-gui-mobile/src/forge/adventure/scene/TradeScene.java` | **New** — two-panel trade UI, offer serialization, TRADE_* handlers, atomic apply |
| `forge-gui-mobile/src/forge/adventure/stage/GameStage.java` | TRADE_* cases in `registerClientListener()`; host `onTradeEventCallback` wired in `enter()` |
| `forge-gui-mobile/src/forge/adventure/stage/WorldStage.java` | Added `initiateTradeWithNearest()` (range check + TRADE_REQUEST) |
| `forge-gui-mobile/src/forge/adventure/stage/GameHUD.java` | Added `tradeButton`; shown on world map during multiplayer, positioned in `enter()` |

## Deployment Details
*   **Target**: `D:/Games/ForgeMTG`
*   **Build Command**: `apache-maven-3.9.15/bin/mvn.cmd clean install -pl forge-gui-mobile-dev -am "-DskipTests" "-Dcheckstyle.skip=true"` (total reactor time ~50s)
*   **Artifact Replaced**: `forge-gui-mobile-dev-2.0.13-SNAPSHOT-jar-with-dependencies.jar`

---
*Generated by Claude Code*
