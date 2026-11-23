// Play Asset Delivery pack holding the Pocket TTS ONNX model (~190 MB).
// "install-time": Google Play downloads it together with the app, so the model
// is available offline from first launch through the regular AssetManager.
plugins {
    id("com.android.asset-pack")
}

assetPack {
    packName.set("model_pack")
    dynamicDelivery {
        deliveryType.set("install-time")
    }
}
