package com.aria.companion.external;

import java.net.InetAddress;
import java.net.UnknownHostException;

/**
 * Pluggable DNS resolver allowing pre-flight IP validation and deterministic offline testing.
 */
@FunctionalInterface
public interface DnsResolver {
    InetAddress[] resolveAll(String host) throws UnknownHostException;

    DnsResolver SYSTEM = InetAddress::getAllByName;
}
