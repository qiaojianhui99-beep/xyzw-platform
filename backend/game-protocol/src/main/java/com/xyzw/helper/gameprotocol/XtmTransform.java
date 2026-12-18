package com.xyzw.helper.gameprotocol;

/**
 * xtm 通道的可插拔变换。
 *
 * <p>旧版 bonProtocol.js 的 xtm 实现完全依赖外部注入的 {@code globalThis.XXTEA}：
 * 该对象不存在时 encrypt/decrypt 都是原样透传。仓库内没有该外部实现的密钥与协议细节，
 * 因此这里保持同等语义：默认透传，并预留 SPI 供确认后接入。</p>
 */
public interface XtmTransform {

    XtmTransform IDENTITY = new XtmTransform() {
        @Override
        public byte[] encrypt(byte[] input) {
            return input;
        }

        @Override
        public byte[] decrypt(byte[] input) {
            return input;
        }
    };

    byte[] encrypt(byte[] input);

    byte[] decrypt(byte[] input);
}
