package com.fluxdown.app.service;

interface IIslandNetwork {
    boolean block(int uid);
    boolean restore();
    void destroy();
}
