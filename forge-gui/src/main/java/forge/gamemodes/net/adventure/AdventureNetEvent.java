package forge.gamemodes.net.adventure;

import forge.gamemodes.net.event.NetEvent;
import forge.gamemodes.net.server.RemoteClient;

import java.io.Serializable;

/**
 * Envelope for all Adventure map network events.
 * Kept separate from ProtocolMethod/GuiGameEvent to avoid polluting match interfaces.
 * The payload type for each event type is documented on the Type enum.
 */
public class AdventureNetEvent implements NetEvent {

    private static final long serialVersionUID = 1L;

    public enum Type {
        /** Server → All clients. Payload: WorldData (full save snapshot). */
        MAP_SYNC,
        /** Client → Server (intent), then Server → All (confirmed delta).
         *  Payload: float[] { playerIndex, x, y } */
        PLAYER_MOVE,
        /** Server → All. Payload: String[] { name, spawnX, spawnY } */
        PLAYER_JOIN,
        /** Server → All. Payload: Integer playerIndex */
        PLAYER_LEAVE,
        /** Server → All. Payload: Serializable EnemyData — clients cast on receipt. */
        BATTLE_INIT,
        /** Server → All. Payload: Boolean — true if humans won. */
        BATTLE_END,
        /** Server → All. Payload: int[] { objectId, playerIndex } */
        OBJECT_LOCK,
        /** Server → All. Payload: Integer objectId */
        OBJECT_UNLOCK,
        /** Server → All. No payload. Signals all clients to close the lobby and enter the adventure world. */
        WORLD_START,
        /**
         * Client → Server. Payload: String[] { name, spriteName, hpStr, deckCardList }.
         * Server stores per-slot, then re-broadcasts to all as String[] { slotIndexStr, spriteName, hpStr }.
         */
        PLAYER_STATE,
        /** Server → All. Payload: String poiId — host entered this POI; clients should follow. */
        PLAYER_ENTER_POI,
        /** Server → All. No payload — host returned to the world map; clients should follow. */
        PLAYER_EXIT_POI,
        /**
         * Client → Server. Payload: EnemyData (Serializable).
         * Client has collided with an enemy and wants to start a co-op battle.  The host
         * receives this, calls its own initiateBattle() flow which broadcasts BATTLE_INIT
         * to everyone (including the requester) so all players enter the same DuelScene.
         */
        BATTLE_REQUEST,
        /**
         * Server → All. Payload: AdventureEventData (Serializable).
         * Host has entered an event; clients should open the same EventScene with this data so they
         * can draft / build decks locally against the shared seed.
         */
        EVENT_INIT,
        /**
         * Client → Server. Payload: Integer slotIndex.
         * Client has finalized its event deck and is ready to start matches.
         * Host tracks ready clients and gates startRound() on all being ready.
         */
        EVENT_READY,

        /**
         * Client A → Server → Client B. Payload: int[] { fromSlot, toSlot }.
         * Player A wants to open a trade session with player B.
         * Server routes to toSlot; if toSlot == 0 fires onTradeEventCallback on the host.
         */
        TRADE_REQUEST,

        /**
         * Client B → Server → Client A. Payload: int[] { fromSlot, toSlot, 1 or 0 }.
         * Player B accepts (1) or declines (0) a pending trade request.
         * On accept both players are expected to open TradeScene.
         * On decline a TRADE_CANCEL is routed back to the initiator.
         */
        TRADE_RESPONSE,

        /**
         * Either client → Server → partner. Payload: String[] where
         *   [0] = sending slot index (as string),
         *   [1..] = offer entries: "ITEM:itemName" or "CARD:cardName|setCode|count".
         * Replaces the sender's full offer; partner's TradeScene refreshes their side.
         */
        TRADE_UPDATE,

        /**
         * Either client → Server → partner. Payload: int[] { slot, 1 or 0 }.
         * 1 = ready to execute; 0 = unready (offer still being edited).
         * When the server sees both participants ready it broadcasts TRADE_COMPLETE.
         */
        TRADE_READY,

        /**
         * Either client → Server → partner. Payload: Integer slot.
         * Cancels the active trade session from either side.
         * Server routes to the partner and clears its own trade state.
         */
        TRADE_CANCEL,

        /**
         * Server → both participants. Payload: String[] where entries alternate between
         *   "FROM:N" / "TO:N" slot markers and "ITEM:name" / "CARD:name|set|count" offer lines.
         * Each side removes the items/cards they offered and adds what they received.
         */
        TRADE_COMPLETE,
    }

    public final Type type;
    public final Serializable payload;
    public int sequenceNumber;

    public AdventureNetEvent(final Type type, final Serializable payload) {
        this.type    = type;
        this.payload = payload;
    }

    @Override
    public void updateForClient(final RemoteClient client) {
        // Same event broadcast to all clients; no per-client mutation needed.
    }

    @Override
    public String toString() {
        return "AdventureNetEvent{" + type + ", seq=" + sequenceNumber + "}";
    }
}
