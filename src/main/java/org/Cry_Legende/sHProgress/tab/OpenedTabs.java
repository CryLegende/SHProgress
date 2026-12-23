package org.Cry_Legende.sHProgress.tab;

import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientAdvancementTab;

/**
 * Le client prévient quand le joueur ouvre l'écran des progrès ou change d'onglet : c'est le seul moment où ses comptes
 * lui sont envoyés. Appelé par le fil réseau : ne fait que noter.
 */
public final class OpenedTabs extends PacketListenerAbstract {

    private final Viewers viewers;

    public OpenedTabs(Viewers viewers) {
        super(PacketListenerPriority.MONITOR);
        this.viewers = viewers;
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getPacketType() != PacketType.Play.Client.ADVANCEMENT_TAB || event.getUser().getUUID() == null) {
            return;
        }
        WrapperPlayClientAdvancementTab packet = new WrapperPlayClientAdvancementTab(event);
        event.markForReEncode(false); // lu, pas modifié
        if (packet.getAction() == WrapperPlayClientAdvancementTab.Action.OPENED_TAB) {
            packet.getTabId().ifPresent(tab -> viewers.opened(event.getUser().getUUID(), tab));
        }
    }
}
