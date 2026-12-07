package com.mvv.proxy.engine;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.Socket;

/** Выводит сокет из-под VPN, чтобы его трафик шёл напрямую (иначе получится петля). */
public interface Protector {
    void guard(Socket s) throws IOException;
    void guard(DatagramSocket d) throws IOException;
}
