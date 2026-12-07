package com.mvv.proxy.engine;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

/** Настройки маршрутизации. Создаётся заново при каждом изменении и подменяется целиком. */
public final class Config {
    public static final class Server {
        public String name = "";
        public String scheme = "socks5";   // http | https | socks4 | socks5
        public String host = "";
        public String username = "";
        public String password = "";
        public int port;
        public volatile InetAddress addr;  // адрес сервера, определённый заранее (до включения VPN)
    }

    public String mode = "selected";       // selected | all | except
    public List<String> sites = new ArrayList<>();
    public boolean bypassLocal = true;
    public boolean blockOnFail = true;
    public Server server;                  // активный сервер или null
}
