package org.Cry_Legende.sHProgress.tab;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.injector.ChannelInjector;
import com.github.retrooper.packetevents.manager.player.PlayerManager;
import com.github.retrooper.packetevents.manager.protocol.ProtocolManager;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.netty.NettyManager;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import io.github.retrooper.packetevents.impl.netty.NettyManagerImpl;
import org.Cry_Legende.sHProgress.tree.Texts;

import java.lang.reflect.Proxy;
import java.time.format.DateTimeFormatter;

/** Environnement de paquets sans serveur : les paquets s'écrivent dans un tampon netty, version du serveur 26.3. */
public final class PacketEnv {

    /** Textes de l'onglet, comme ceux de messages.yml. */
    public static final Texts TEXTS = new Texts("&f%compte% &7/ %total%", "&7Premier : &e%joueur%&7, le %date%", "&7Premier : &e%joueur%",
        DateTimeFormatter.ofPattern("dd/MM/yyyy"), "&c???", "&7Un secret du serveur, à vous de le trouver.", "BOOK");

    private static final NettyManager NETTY = new NettyManagerImpl();
    private static boolean installed;

    private PacketEnv() {
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, ServerVersion version) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
            if (method.getName().equals("getVersion")) {
                return version;
            }
            return null;
        });
    }

    public static synchronized void install() {
        if (installed) {
            return;
        }
        ServerManager server = proxy(ServerManager.class, ServerVersion.V_26_3);
        PacketEvents.setAPI(new PacketEventsAPI<Object>() {
            @Override
            public boolean isLoaded() {
                return true;
            }

            @Override
            public void init() {
            }

            @Override
            public boolean isInitialized() {
                return true;
            }

            @Override
            public boolean isTerminated() {
                return false;
            }

            @Override
            public Object getPlugin() {
                return null;
            }

            @Override
            public ServerManager getServerManager() {
                return server;
            }

            @Override
            public ProtocolManager getProtocolManager() {
                return null;
            }

            @Override
            public PlayerManager getPlayerManager() {
                return null;
            }

            @Override
            public NettyManager getNettyManager() {
                return NETTY;
            }

            @Override
            public ChannelInjector getInjector() {
                return null;
            }
        });
        installed = true;
    }

    /** Taille en octets du contenu du paquet, sans l'identifiant ni l'en-tête de trame, pour un client 26.3. */
    public static int size(PacketWrapper<?> wrapper) {
        install();
        Object buffer = NETTY.getByteBufAllocationOperator().buffer();
        wrapper.setServerVersion(ServerVersion.V_26_3);
        wrapper.setClientVersion(ClientVersion.V_26_3);
        wrapper.buffer = buffer;
        wrapper.write();
        int size = NETTY.getByteBufOperator().writerIndex(buffer);
        NETTY.getByteBufOperator().release(buffer);
        return size;
    }
}
