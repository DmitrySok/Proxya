package com.mvv.proxy.engine;

import org.junit.Test;
import static org.junit.Assert.*;

public class RouterTest {
    @Test public void allModeRoutesExternalHostsThroughProxy() {
        Config c = new Config();
        c.mode = "all";
        assertTrue(Router.proxyForHost("example.com", c));
    }

    @Test public void selectedModeMatchesExactDomainAndSubdomains() {
        Config c = new Config();
        c.mode = "selected";
        c.sites.add("example.com");
        assertTrue(Router.proxyForHost("example.com", c));
        assertTrue(Router.proxyForHost("cdn.example.com", c));
        assertFalse(Router.proxyForHost("notexample.com", c));
        assertFalse(Router.proxyForHost("elsewhere.test", c));
    }

    @Test public void exceptModeLeavesListedDomainsDirect() {
        Config c = new Config();
        c.mode = "except";
        c.sites.add("example.com");
        assertFalse(Router.proxyForHost("example.com", c));
        assertFalse(Router.proxyForHost("api.example.com", c));
        assertTrue(Router.proxyForHost("elsewhere.test", c));
    }

    @Test public void localBypassIsAppliedInAllMode() {
        Config c = new Config();
        c.mode = "all";
        c.bypassLocal = true;
        assertFalse(Router.proxyForHost("printer.local", c));
        assertFalse(Router.proxyForHost("192.168.1.10", c));
        assertTrue(Router.proxyForHost("example.com", c));
    }

    @Test public void localBypassCanBeDisabled() {
        Config c = new Config();
        c.mode = "all";
        c.bypassLocal = false;
        assertTrue(Router.proxyForHost("printer.local", c));
    }
}
