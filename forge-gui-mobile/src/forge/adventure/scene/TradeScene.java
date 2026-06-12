package forge.adventure.scene;

import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.scenes.scene2d.ui.Dialog;
import forge.Forge;
import forge.adventure.data.ItemData;
import forge.adventure.player.AdventurePlayer;
import forge.adventure.stage.GameHUD;
import forge.adventure.util.Controls;
import forge.adventure.util.Current;
import forge.deck.CardPool;
import forge.gamemodes.net.adventure.AdventureNetEvent;
import forge.gamemodes.net.adventure.AdventureNetSession;
import forge.item.PaperCard;
import forge.model.FModel;
import forge.screens.FScreen;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Scene for player-to-player item and card trading in Adventure multiplayer.
 *
 * The UI is a full deck-editor-style {@link TradeScreen} (card art lists, search,
 * filters) hosted through {@link ForgeScene}; this class owns the trade state and
 * the network protocol.
 *
 * Protocol (unchanged from the scene2d version):
 *   Offer changes → TRADE_UPDATE sent to partner via server.
 *   Ready toggle  → TRADE_READY  sent to partner via server.
 *   Cancel        → TRADE_CANCEL sent to server.
 *   TRADE_COMPLETE received → applyTradeComplete() removes offered assets,
 *                             adds received assets, returns to previous scene.
 *
 * Any TRADE_UPDATE (sent or received) voids both ready states — the server clears
 * its ready set on update, and both clients mirror that locally — so an offer can
 * never be swapped after the partner has confirmed.
 */
public class TradeScene extends ForgeScene {

    // -------------------------------------------------------------------------
    // Singleton
    // -------------------------------------------------------------------------

    private static TradeScene instance;

    public static TradeScene instance() {
        if (instance == null) instance = new TradeScene();
        return instance;
    }

    private TradeScene() {
    }

    // -------------------------------------------------------------------------
    // State
    // -------------------------------------------------------------------------

    private TradeScreen screen;

    private Scene previousScene;
    private int    mySlot      = -1;
    private int    partnerSlot = -1;
    private String partnerName = "";

    /** Items the local player has added to their offer. */
    private final List<ItemData> myItemOffer = new ArrayList<>();
    /** Cards the local player has added to their offer. */
    private final CardPool myCardOffer = new CardPool();
    /** Partner's current offer (raw ITEM:/CARD: entries), as received via TRADE_UPDATE. */
    private final List<String> theirOffer = new ArrayList<>();

    private boolean myReady      = false;
    private boolean partnerReady = false;

    // -------------------------------------------------------------------------
    // Scene lifecycle
    // -------------------------------------------------------------------------

    @Override
    public void enter() {
        screen = null; //rebuild so all pages start from the current trade state
        getScreen();
        super.enter();
        Forge.retainOnlyCurrentScreen();
        GameHUD.getInstance().getTouchpad().setVisible(false);
    }

    @Override
    public FScreen getScreen() {
        if (screen == null)
            screen = new TradeScreen();
        return screen;
    }

    private boolean isScreenActive() {
        return screen != null && Forge.getCurrentScene() == this;
    }

    // -------------------------------------------------------------------------
    // Entry points
    // -------------------------------------------------------------------------

    /** Overrides the scene to return to when the trade is done or cancelled. */
    public void setPreviousScene(final Scene scene) {
        previousScene = scene;
    }

    /**
     * Called when the local player has accepted an incoming request, or the host's
     * TRADE_RESPONSE callback fires. Prepares this scene as one of the two participants.
     */
    public void enterAsTradePeer(final int partner, final String name) {
        partnerSlot  = partner;
        partnerName  = name;
        mySlot       = AdventureNetSession.getInstance().mySlotIndex;
        myItemOffer.clear();
        myCardOffer.clear();
        theirOffer.clear();
        myReady      = false;
        partnerReady = false;
    }

    /**
     * Shows a dialog (on top of the current scene) when an incoming trade request
     * arrives. The dialog lets the local player accept or decline without leaving
     * the world/map.
     */
    public void showIncomingRequest(final int fromSlot, final String fromName) {
        final Dialog dialog = new Dialog("Trade Request", Controls.getSkin()) {
            @Override
            protected void result(final Object object) {
                final boolean accepted = Boolean.TRUE.equals(object);
                sendTradeResponse(fromSlot, accepted);
                if (accepted) {
                    enterAsTradePeer(fromSlot, fromName);
                    previousScene = Forge.getCurrentScene();
                    Forge.switchScene(TradeScene.instance());
                }
            }
        };
        dialog.text(fromName + " wants to trade with you.");
        dialog.button("Accept", true);
        dialog.button("Decline", false);
        showOverlayDialog(dialog);
    }

    /** Called when the initiator's request was declined. */
    public void showDeclined() {
        final Dialog dialog = new Dialog("Trade Declined", Controls.getSkin());
        dialog.text(partnerName + " declined the trade.");
        dialog.button("OK");
        showOverlayDialog(dialog);
        resetState();
    }

    // -------------------------------------------------------------------------
    // Incoming network events (called on GDX thread)
    // -------------------------------------------------------------------------

    /** Replace the partner's displayed offer with the latest payload from TRADE_UPDATE. */
    public void updatePartnerOffer(final String[] data) {
        theirOffer.clear();
        // data[0] is the sender's slot index; skip it.
        for (int i = 1; i < data.length; i++) theirOffer.add(data[i]);
        // The server clears all ready states on any offer change; mirror that here.
        myReady      = false;
        partnerReady = false;
        if (isScreenActive()) screen.onPartnerOfferChanged();
    }

    /** Reflect the partner's ready state in the UI. */
    public void setPartnerReady(final boolean ready) {
        partnerReady = ready;
        if (isScreenActive()) screen.updateStatus();
    }

    /** Partner (or server) cancelled the trade. */
    public void onTradeCancelled() {
        if (Forge.getCurrentScene() == this) {
            leaveScene();
        }
        // Show the toast after leaving so it lands on the scene we return to.
        showToast("Trade Cancelled", "The trade was cancelled.");
        resetState();
    }

    /**
     * Server confirmed both sides ready. Apply the exchange locally and leave.
     *
     * @param data      the TRADE_COMPLETE payload (FROM:N / ITEM: / CARD: / TO:N lines)
     * @param localSlot this player's slot index
     */
    public void applyTradeComplete(final String[] data, final int localSlot) {
        // Parse two offer segments out of the payload.
        int fromSlot = -1, toSlot = -1;
        final List<String> fromOffer = new ArrayList<>(), toOffer = new ArrayList<>();
        List<String> current = null;
        for (final String entry : data) {
            if (entry.startsWith("FROM:")) {
                try { fromSlot = Integer.parseInt(entry.substring(5)); } catch (NumberFormatException ignored) {}
                current = fromOffer;
            } else if (entry.startsWith("TO:")) {
                try { toSlot = Integer.parseInt(entry.substring(3)); } catch (NumberFormatException ignored) {}
                current = toOffer;
            } else if (current != null) {
                current.add(entry);
            }
        }

        final AdventurePlayer player = Current.player();
        final List<String> given    = (localSlot == fromSlot) ? fromOffer : toOffer;
        final List<String> received = (localSlot == fromSlot) ? toOffer   : fromOffer;

        // Remove what we offered.
        for (final String entry : given) {
            if (entry.startsWith("ITEM:")) {
                player.removeItem(entry.substring(5));
            } else if (entry.startsWith("CARD:")) {
                applyCardRemoval(player, entry.substring(5));
            }
        }
        // Add what we received.
        for (final String entry : received) {
            if (entry.startsWith("ITEM:")) {
                player.addItem(entry.substring(5));
            } else if (entry.startsWith("CARD:")) {
                applyCardAddition(player, entry.substring(5));
            }
        }

        // Leave first so the confirmation toast lands on the scene we return to.
        leaveScene();
        showToast("Trade Complete", "Trade complete!");
        resetState();
    }

    // -------------------------------------------------------------------------
    // UI-facing state accessors and actions (called by TradeScreen)
    // -------------------------------------------------------------------------

    public String getPartnerName() {
        return partnerName;
    }

    public boolean isMyReady() {
        return myReady;
    }

    public boolean isPartnerReady() {
        return partnerReady;
    }

    public CardPool getMyCardOffer() {
        return myCardOffer;
    }

    public boolean isItemOffered(final ItemData item) {
        return myItemOffer.contains(item);
    }

    /** Partner's offered cards resolved to PaperCards (for the read-only offer page). */
    public CardPool getTheirCardPool() {
        final CardPool pool = new CardPool();
        for (final String entry : theirOffer) {
            if (entry.startsWith("CARD:")) {
                final PaperCard card = resolveCard(entry.substring(5));
                if (card != null) pool.add(card, 1);
            }
        }
        return pool;
    }

    /** Partner's offered item names. */
    public List<String> getTheirItemNames() {
        final List<String> names = new ArrayList<>();
        for (final String entry : theirOffer) {
            if (entry.startsWith("ITEM:")) names.add(entry.substring(5));
        }
        return names;
    }

    /**
     * Adds up to qty copies of a card to the local offer (bounded by unoffered copies owned).
     * @return true if at least one copy was added
     */
    public boolean offerCards(final PaperCard card, final int qty) {
        final int owned   = Current.player().getCards().count(card);
        final int already = myCardOffer.count(card);
        final int n = Math.min(qty, owned - already);
        if (n <= 0) return false;
        myCardOffer.add(card, n);
        onMyOfferChanged();
        return true;
    }

    /** Removes up to qty copies of a card from the local offer. */
    public void takeBackCards(final PaperCard card, final int qty) {
        myCardOffer.remove(card, qty);
        onMyOfferChanged();
    }

    /** Adds the item to the offer if absent, removes it if present. */
    public void toggleItemOffer(final ItemData item) {
        if (!myItemOffer.remove(item)) myItemOffer.add(item);
        onMyOfferChanged();
    }

    /** Ready/Unready button. */
    public void toggleMyReady() {
        myReady = !myReady;
        sendTradeReady(myReady);
        if (isScreenActive()) screen.updateStatus();
    }

    /** Cancel button, tab-header back button, and Escape all route here. */
    public void cancelTradeFromUi() {
        sendTradeCancel();
        leaveScene();
        resetState();
    }

    private void onMyOfferChanged() {
        // Changing an offer voids both ready states (the server clears its set on TRADE_UPDATE).
        myReady      = false;
        partnerReady = false;
        broadcastMyOffer();
        if (isScreenActive()) screen.updateStatus();
    }

    // -------------------------------------------------------------------------
    // Network send helpers
    // -------------------------------------------------------------------------

    private void broadcastMyOffer() {
        final List<String> payload = new ArrayList<>();
        payload.add(String.valueOf(mySlot));
        for (final ItemData item : myItemOffer) payload.add("ITEM:" + item.name);
        for (final Map.Entry<PaperCard, Integer> e : myCardOffer) {
            final String key = cardKey(e.getKey());
            for (int i = 0; i < e.getValue(); i++) payload.add("CARD:" + key);
        }
        sendTradeEvent(AdventureNetEvent.Type.TRADE_UPDATE, payload.toArray(new String[0]));
    }

    private void sendTradeResponse(final int fromSlot, final boolean accepted) {
        // Read our slot from the session directly: this fires from the accept dialog
        // BEFORE enterAsTradePeer() sets the mySlot field, so the field is still stale here.
        final int myIdx = AdventureNetSession.getInstance().mySlotIndex;
        sendTradeEvent(AdventureNetEvent.Type.TRADE_RESPONSE,
                new int[]{ fromSlot, myIdx, accepted ? 1 : 0 });
    }

    private void sendTradeReady(final boolean ready) {
        sendTradeEvent(AdventureNetEvent.Type.TRADE_READY,
                new int[]{ mySlot, ready ? 1 : 0 });
    }

    private void sendTradeCancel() {
        sendTradeEvent(AdventureNetEvent.Type.TRADE_CANCEL, mySlot);
    }

    /** Unified send: routes through the server lobby (host) or the client connection. */
    private void sendTradeEvent(final AdventureNetEvent.Type type, final java.io.Serializable payload) {
        final AdventureNetSession session = AdventureNetSession.getInstance();
        final AdventureNetEvent event = new AdventureNetEvent(type, payload);
        if (session.isActiveHost() && session.serverLobby != null) {
            session.serverLobby.routeTradeEvent(event);
        } else if (session.isActiveClient() && session.client != null) {
            try { session.client.send(event); }
            catch (Exception ex) {
                System.err.println("[Trade] Failed to send " + type + ": " + ex.getMessage());
            }
        }
    }

    // -------------------------------------------------------------------------
    // Utility
    // -------------------------------------------------------------------------

    /** Compact card identifier: "name|setCode|collectorNumber". */
    private static String cardKey(final PaperCard card) {
        return card.getName() + "|" + card.getEdition() + "|" + card.getCollectorNumber();
    }

    private static void applyCardRemoval(final AdventurePlayer player, final String key) {
        final PaperCard card = resolveCard(key);
        if (card != null) player.getCards().remove(card, 1);
    }

    private static void applyCardAddition(final AdventurePlayer player, final String key) {
        final PaperCard card = resolveCard(key);
        if (card != null) player.getCards().add(card, 1);
    }

    private static PaperCard resolveCard(final String key) {
        final String[] parts = key.split("\\|");
        if (parts.length < 2) return null;
        final String name = parts[0];
        final String set  = parts[1];
        try {
            return FModel.getMagicDb().getCommonCards().getCard(name, set);
        } catch (Exception e) {
            return FModel.getMagicDb().getCommonCards().getCard(name);
        }
    }

    private void leaveScene() {
        if (previousScene != null) {
            Forge.switchScene(previousScene);
            previousScene = null;
        } else {
            Forge.switchToLast();
        }
    }

    private void resetState() {
        myItemOffer.clear();
        myCardOffer.clear();
        theirOffer.clear();
        myReady      = false;
        partnerReady = false;
        mySlot       = -1;
        partnerSlot  = -1;
        partnerName  = "";
        AdventureNetSession.getInstance().tradePartnerSlot = -1;
    }

    /**
     * Returns a Stage suitable for attaching an overlay dialog on top of the current
     * scene. UIScene-based scenes (towns, POIs, menus) expose their own stage;
     * HudScene-based scenes (the world map and dungeon maps) render through the
     * always-present GameHUD, which is a Stage.
     */
    private Stage getOverlayStage() {
        final Scene current = Forge.getCurrentScene();
        if (current instanceof UIScene) return ((UIScene) current).stage;
        return GameHUD.getInstance();
    }

    private void showToast(final String title, final String message) {
        final Dialog dialog = new Dialog(title, Controls.getSkin());
        dialog.text(message);
        dialog.button("OK");
        showOverlayDialog(dialog);
    }

    /** Shows a dialog on the current scene's stage, guarding against a null target. */
    private void showOverlayDialog(final Dialog dialog) {
        final Stage target = getOverlayStage();
        if (target != null) dialog.show(target);
    }
}
