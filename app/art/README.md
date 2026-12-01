# App icon

`EmblemRender.java` renders ROCKETRY's CI symbol (the curves of `mobile/res/drawable/ic_brand.xml`) as a metal emblem. It needs only a JDK.

    java EmblemRender.java ../mobile/res/drawable/ic_brand.xml icon-full.png 1728 1728 270 0.488 0.512 400
    java EmblemRender.java ../mobile/res/drawable/ic_brand.xml feature-back.png 2048 1000 345 0.765 0.51 324

- `icon-full.png` is the whole 108 dp adaptive icon. Scaled to 432 px it is `mobile/res/mipmap-xxxhdpi/app_icon_metal.png`.
- Its middle 1152 px (72 dp, what launchers show) is the 512 px Google Play icon.
- `feature-back.png` is the background of the Google Play feature graphic; the logo and text are added on top.

The shape of the symbol must not be changed. Its middle stripe, a separate path in the CI vector, is orange metal.