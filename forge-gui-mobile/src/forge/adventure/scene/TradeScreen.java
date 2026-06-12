package forge.adventure.scene;

import com.badlogic.gdx.graphics.g2d.Sprite;
import com.badlogic.gdx.utils.Align;
import forge.Forge;
import forge.Graphics;
import forge.adventure.data.ItemData;
import forge.adventure.util.Current;
import forge.assets.FImage;
import forge.assets.FSkinFont;
import forge.assets.FSkinImage;
import forge.card.CardZoom;
import forge.deck.CardPool;
import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.item.InventoryItem;
import forge.item.PaperCard;
import forge.itemmanager.CardManager;
import forge.itemmanager.ColumnDef;
import forge.itemmanager.ItemColumn;
import forge.itemmanager.ItemManager;
import forge.itemmanager.ItemManagerConfig;
import forge.menu.FDropDownMenu;
import forge.menu.FMenuItem;
import forge.screens.FScreen;
import forge.screens.TabPageScreen;
import forge.toolbox.FButton;
import forge.toolbox.FDisplayObject;
import forge.toolbox.FLabel;
import forge.toolbox.FScrollPane;
import forge.toolbox.GuiChoose;
import forge.util.ItemPool;
import forge.util.Utils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * FScreen for player-to-player trading, modeled on the Adventure deck editor.
 *
 * Tabs:
 *   Collection  — the local player's full card collection (minus offered copies),
 *                 with the deck editor's card list (art thumbnails, search, filters).
 *                 Tap a card to offer one copy; long-press for "offer N".
 *   Your Offer  — cards currently offered; tap to take one back.
 *   Their Offer — read-only live view of the partner's offer; tap to zoom.
 *   Items       — toggleable list of the player's items plus the partner's offered items.
 *
 * A persistent bottom bar shows trade status and hosts the Cancel / Ready buttons.
 * All trade state and networking lives in {@link TradeScene}; this class is pure UI.
 */
public class TradeScreen extends TabPageScreen<TradeScreen> {

    private final CollectionPage collectionPage;
    private final OfferPage myOfferPage;
    private final TheirOfferPage theirOfferPage;
    private final ItemsPage itemsPage;

    private final FLabel statusLabel = add(new FLabel.Builder()
            .font(FSkinFont.get(12)).align(Align.center).build());
    private final FButton btnCancel = add(new FButton("Cancel", e -> TradeScene.instance().cancelTradeFromUi()));
    private final FButton btnReady = add(new FButton("Ready", e -> TradeScene.instance().toggleMyReady()));

    @SuppressWarnings("unchecked")
    public TradeScreen() {
        super(e -> TradeScene.instance().cancelTradeFromUi(),
                new CollectionPage(), new OfferPage(), new TheirOfferPage(), new ItemsPage());
        collectionPage = (CollectionPage) tabPages.get(0);
        myOfferPage = (OfferPage) tabPages.get(1);
        theirOfferPage = (TheirOfferPage) tabPages.get(2);
        itemsPage = (ItemsPage) tabPages.get(3);
        updateDecksUsingMyCards();
        updateStatus();
    }

    /** Called by TradeScene when a TRADE_UPDATE arrives from the partner. */
    public void onPartnerOfferChanged() {
        theirOfferPage.refresh();
        itemsPage.rebuild();
        updateStatus();
    }

    /** Refreshes the status line and the Ready button label from TradeScene state. */
    public void updateStatus() {
        TradeScene trade = TradeScene.instance();
        btnReady.setText(trade.isMyReady() ? "Unready" : "Ready");
        String partner = trade.getPartnerName();
        if (trade.isMyReady() && trade.isPartnerReady()) {
            statusLabel.setText("Both players ready — completing trade...");
        } else if (trade.isPartnerReady()) {
            statusLabel.setText(partner + " is ready. Press Ready to complete the trade.");
        } else if (trade.isMyReady()) {
            statusLabel.setText("Waiting for " + partner + "...");
        } else {
            statusLabel.setText("Trading with " + partner + ". Add cards or items, then press Ready.");
        }
    }

    @Override
    public void onClose(Consumer<Boolean> canCloseCallback) {
        //Escape/back must tear the trade down like Cancel; navigation is handled by the scene switch.
        TradeScene.instance().cancelTradeFromUi();
        if (canCloseCallback != null)
            canCloseCallback.accept(false);
    }

    @Override
    public FScreen getLandscapeBackdropScreen() {
        return null;
    }

    @Override
    protected boolean canActivateTabPage() {
        return true; //pages must refresh even while the screen is being opened
    }

    @Override
    protected void doLayout(float startY, float width, float height) {
        float padding = Utils.scale(3);
        float buttonHeight = Utils.AVG_FINGER_HEIGHT * 0.9f;
        float bottomHeight = buttonHeight + 2 * padding;
        super.doLayout(startY, width, height - bottomHeight);

        float y = height - bottomHeight + padding;
        float btnWidth = Math.min(width * 0.25f, Utils.AVG_FINGER_HEIGHT * 3f);
        btnCancel.setBounds(padding, y, btnWidth, buttonHeight);
        btnReady.setBounds(width - btnWidth - padding, y, btnWidth, buttonHeight);
        statusLabel.setBounds(btnWidth + 2 * padding, y, width - 2 * (btnWidth + 2 * padding), buttonHeight);
    }

    // -------------------------------------------------------------------------
    // Column overrides (mirrors AdventureDeckEditor so the adventure configs work
    // outside the deck editor)
    // -------------------------------------------------------------------------

    private static ItemPool<InventoryItem> decksUsingMyCards = new ItemPool<>(InventoryItem.class);

    private static void updateDecksUsingMyCards() {
        ItemPool<InventoryItem> pool = new ItemPool<>(InventoryItem.class);
        for (int i = 0; i < Current.player().getDeckCount(); i++) {
            final Deck deck = Current.player().getDeck(i);
            CardPool main = deck.getMain();
            for (final Map.Entry<PaperCard, Integer> e : main) {
                pool.add(e.getKey());
            }
            if (deck.has(DeckSection.Sideboard)) {
                for (final Map.Entry<PaperCard, Integer> e : deck.get(DeckSection.Sideboard)) {
                    if (!main.contains(e.getKey()))
                        pool.add(e.getKey());
                }
            }
        }
        decksUsingMyCards = pool;
    }

    private static final Function<Map.Entry<InventoryItem, Integer>, Comparable<?>> fnNewCompare = from -> Current.player().newCards.contains((PaperCard) from.getKey()) ? 1 : 0;
    private static final Function<Map.Entry<? extends InventoryItem, Integer>, Object> fnNewGet = from -> Current.player().newCards.contains((PaperCard) from.getKey()) ? "NEW" : "";
    private static final Function<Map.Entry<InventoryItem, Integer>, Comparable<?>> fnDeckCompare = from -> decksUsingMyCards.count(from.getKey());
    private static final Function<Map.Entry<? extends InventoryItem, Integer>, Object> fnDeckGet = from -> Integer.toString(decksUsingMyCards.count(from.getKey()));
    private static final Function<Map.Entry<InventoryItem, Integer>, Comparable<?>> fnPriceCompare = from -> Current.player().cardSellPrice((PaperCard) from.getKey());
    private static final Function<Map.Entry<? extends InventoryItem, Integer>, Object> fnPriceGet = from -> Current.player().cardSellPrice((PaperCard) from.getKey());
    private static final Function<Map.Entry<InventoryItem, Integer>, Comparable<?>> fnFavoriteCompare = from -> Current.player().favoriteCards.contains((PaperCard) from.getKey());
    private static final Function<Map.Entry<? extends InventoryItem, Integer>, Object> fnFavoriteGet = from -> Current.player().favoriteCards.contains((PaperCard) from.getKey()) ? 1 : 0;

    private static Map<ColumnDef, ItemColumn> getColOverrides(ItemManagerConfig config) {
        Map<ColumnDef, ItemColumn> colOverrides = new HashMap<>();
        ItemColumn.addColOverride(config, colOverrides, ColumnDef.NEW, fnNewCompare, fnNewGet);
        ItemColumn.addColOverride(config, colOverrides, ColumnDef.DECKS, fnDeckCompare, fnDeckGet);
        ItemColumn.addColOverride(config, colOverrides, ColumnDef.PRICE, fnPriceCompare, fnPriceGet);
        ItemColumn.addColOverride(config, colOverrides, ColumnDef.FAVORITE, fnFavoriteCompare, fnFavoriteGet);
        return colOverrides;
    }

    // -------------------------------------------------------------------------
    // Card pages
    // -------------------------------------------------------------------------

    private static abstract class TradeCardPage extends TabPage<TradeScreen> {
        protected final CardManager cardManager = add(new AdventureDeckEditor.AdventureCardManager());

        protected TradeCardPage(FImage icon0, ItemManagerConfig config) {
            super("", icon0);
            cardManager.setItemActivateHandler(e -> onCardActivated(cardManager.getSelectedItem()));
            cardManager.setContextMenuBuilder(new ItemManager.ContextMenuBuilder<PaperCard>() {
                @Override
                public void buildMenu(final FDropDownMenu menu, final PaperCard card) {
                    TradeCardPage.this.buildMenu(menu, card);
                }
            });
            cardManager.setup(config, getColOverrides(config));
            updateCaption();
        }

        protected static TradeScene trade() {
            return TradeScene.instance();
        }

        protected void updateCaption() {
            ItemPool<PaperCard> pool = cardManager.getPool();
            caption = captionPrefix() + (pool == null ? "" : " (" + pool.countAll() + ")");
        }

        protected abstract String captionPrefix();
        protected abstract void onCardActivated(PaperCard card);
        protected abstract void buildMenu(final FDropDownMenu menu, final PaperCard card);

        /** Adds a context menu entry that prompts for a quantity when more than one copy is available. */
        protected void addQuantityItem(FDropDownMenu menu, String label, FImage icon, PaperCard card, Consumer<Integer> callback) {
            menu.addItem(new FMenuItem(label, icon, e -> {
                int max = cardManager.getItemCount(card);
                if (max <= 0)
                    return;
                if (max == 1)
                    callback.accept(1);
                else
                    GuiChoose.getInteger(card + " - " + label + " " + Forge.getLocalizer().getMessage("lblHowMany"), 1, max, 20, callback);
            }));
        }

        @Override
        protected void doLayout(float width, float height) {
            cardManager.setBounds(0, 0, width, height);
        }
    }

    private static class CollectionPage extends TradeCardPage {
        private CollectionPage() {
            super(FSkinImage.QUEST_BOX, ItemManagerConfig.ADVENTURE_EDITOR_POOL);
            cardManager.setBtnAdvancedSearchOptions(true);
        }

        @Override
        protected String captionPrefix() {
            return "Collection";
        }

        @Override
        protected void onActivate() {
            refresh();
        }

        private void refresh() {
            CardPool pool = new CardPool();
            pool.addAll(Current.player().getCards());
            for (final Map.Entry<PaperCard, Integer> e : trade().getMyCardOffer()) {
                pool.remove(e.getKey(), e.getValue());
            }
            cardManager.setPool(pool);
            updateCaption();
        }

        private void offer(PaperCard card, int qty) {
            if (!trade().offerCards(card, qty))
                return;
            cardManager.removeItem(card, qty);
            updateCaption();
            parentScreen.myOfferPage.cardManager.addItem(card, qty);
            parentScreen.myOfferPage.updateCaption();
            parentScreen.updateStatus();
        }

        @Override
        protected void onCardActivated(PaperCard card) {
            offer(card, 1);
        }

        @Override
        protected void buildMenu(FDropDownMenu menu, final PaperCard card) {
            addQuantityItem(menu, "Add to offer", Forge.hdbuttons ? FSkinImage.HDPLUS : FSkinImage.PLUS, card,
                    n -> offer(card, n));
        }
    }

    private static class OfferPage extends TradeCardPage {
        private OfferPage() {
            super(Forge.hdbuttons ? FSkinImage.HDLIBRARY : FSkinImage.DECKLIST, ItemManagerConfig.ADVENTURE_SIDEBOARD);
        }

        @Override
        protected String captionPrefix() {
            return "Your Offer";
        }

        @Override
        protected void onActivate() {
            cardManager.setPool(new CardPool(trade().getMyCardOffer()));
            updateCaption();
        }

        private void takeBack(PaperCard card, int qty) {
            trade().takeBackCards(card, qty);
            cardManager.removeItem(card, qty);
            updateCaption();
            parentScreen.collectionPage.cardManager.addItem(card, qty);
            parentScreen.collectionPage.updateCaption();
            parentScreen.updateStatus();
        }

        @Override
        protected void onCardActivated(PaperCard card) {
            takeBack(card, 1);
        }

        @Override
        protected void buildMenu(FDropDownMenu menu, final PaperCard card) {
            addQuantityItem(menu, "Take back", Forge.hdbuttons ? FSkinImage.HDMINUS : FSkinImage.MINUS, card,
                    n -> takeBack(card, n));
        }
    }

    private static class TheirOfferPage extends TradeCardPage {
        private TheirOfferPage() {
            super(Forge.hdbuttons ? FSkinImage.HDSIDEBOARD : FSkinImage.FLASHBACK, ItemManagerConfig.ADVENTURE_SIDEBOARD);
        }

        @Override
        protected String captionPrefix() {
            return "Their Offer";
        }

        @Override
        protected void onActivate() {
            refresh();
        }

        private void refresh() {
            cardManager.setPool(trade().getTheirCardPool());
            updateCaption();
        }

        @Override
        protected void onCardActivated(PaperCard card) {
            CardZoom.show(card);
        }

        @Override
        protected void buildMenu(FDropDownMenu menu, final PaperCard card) {
            //read-only page; card zoom is available by tapping the card
        }
    }

    // -------------------------------------------------------------------------
    // Items page
    // -------------------------------------------------------------------------

    private static class ItemsPage extends TabPage<TradeScreen> {
        private final FScrollPane scroller = add(new FScrollPane() {
            @Override
            protected ScrollBounds layoutAndGetScrollBounds(float visibleWidth, float visibleHeight) {
                float rowHeight = Utils.AVG_FINGER_HEIGHT * 0.8f;
                float y = 0;
                for (FDisplayObject child : getChildren()) {
                    child.setBounds(0, y, visibleWidth, rowHeight);
                    y += rowHeight;
                }
                return new ScrollBounds(visibleWidth, y);
            }
        });

        private ItemsPage() {
            super("Items", FSkinImage.QUEST_GEAR);
        }

        @Override
        protected void onActivate() {
            rebuild();
        }

        private void rebuild() {
            scroller.clear();

            scroller.add(headerLabel("Your Items — tap to offer"));
            boolean anyItems = false;
            for (final ItemData item : Current.player().getItems()) {
                if (item == null)
                    continue;
                anyItems = true;
                final boolean offered = TradeScene.instance().isItemOffered(item);
                scroller.add(new FLabel.Builder()
                        .text((offered ? "[OFFERED]  " : "") + item.name)
                        .icon(itemIcon(item))
                        .align(Align.left)
                        .font(FSkinFont.get(14))
                        .command(e -> {
                            TradeScene.instance().toggleItemOffer(item);
                            rebuild();
                            parentScreen.updateStatus();
                        })
                        .build());
            }
            if (!anyItems)
                scroller.add(plainLabel("(no items)"));

            scroller.add(headerLabel("Their Offered Items"));
            List<String> theirItems = TradeScene.instance().getTheirItemNames();
            if (theirItems.isEmpty())
                scroller.add(plainLabel("(none)"));
            for (final String name : theirItems) {
                ItemData item = lookupItem(name);
                FLabel.Builder builder = new FLabel.Builder()
                        .text(name)
                        .align(Align.left)
                        .font(FSkinFont.get(14));
                if (item != null)
                    builder.icon(itemIcon(item));
                scroller.add(builder.build());
            }
            scroller.revalidate();
        }

        private static ItemData lookupItem(String name) {
            try {
                return forge.adventure.data.ItemListData.getItem(name);
            } catch (Exception e) {
                return null;
            }
        }

        private static FLabel headerLabel(String text) {
            return new FLabel.Builder().text(text).align(Align.center).font(FSkinFont.get(14)).build();
        }

        private static FLabel plainLabel(String text) {
            return new FLabel.Builder().text(text).align(Align.left).font(FSkinFont.get(14)).build();
        }

        private static FImage itemIcon(ItemData item) {
            Sprite sprite = null;
            try {
                sprite = item.sprite();
            } catch (Exception ignored) {
            }
            if (sprite == null)
                return FSkinImage.QUEST_NOTES;
            final Sprite s = sprite;
            return new FImage() {
                @Override
                public float getWidth() {
                    return s.getRegionWidth();
                }

                @Override
                public float getHeight() {
                    return s.getRegionHeight();
                }

                @Override
                public void draw(Graphics g, float x, float y, float w, float h) {
                    g.drawImage(s, x, y, w, h);
                }
            };
        }

        @Override
        protected void doLayout(float width, float height) {
            scroller.setBounds(0, 0, width, height);
        }
    }
}
