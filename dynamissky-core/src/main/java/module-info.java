module org.dynamisengine.sky.core {
    requires org.dynamisengine.sky.api;
    requires org.dynamisengine.vectrix;
    requires org.dynamisengine.vectrix.render;

    exports org.dynamisengine.sky.core;
    exports org.dynamisengine.sky.core.solar;
    exports org.dynamisengine.sky.core.model;
    exports org.dynamisengine.sky.core.scheduler;
    exports org.dynamisengine.sky.core.stars;
    exports org.dynamisengine.sky.core.builder;
    exports org.dynamisengine.sky.core.noise;
}
