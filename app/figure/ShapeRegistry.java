// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.figure;

import info.openrocket.core.rocketcomponent.RocketComponent;
import info.openrocket.core.util.Transformation;
import rocketry.figure.shapes.*;

import java.util.List;

/**
 * Replaces the desktop {@code RocketComponentShapeProvider} (ServiceLoader, stripped by R8) with the
 * same services in the same order as the desktop META-INF/services file, and the same lookup:
 * walk the component's class hierarchy and take the first service registered for that exact class.
 */
public final class ShapeRegistry {
    private static final List<RocketComponentShapeService> SERVICES = List.of(
            new BodyTubeShapes(), new ComponentAssemblyShapes(), new FinSetShapes(), new LaunchLugShapes(),
            new MassComponentShapes(), new ParachuteShapes(), new ParallelStageShapes(), new PodSetShapes(),
            new RailButtonShapes(), new RingComponentShapes(), new RocketComponentShapes(), new ShockCordShapes(),
            new StreamerShapes(), new SymmetricComponentShapes(), new TransitionShapes(), new TubeFinSetShapes(),
            new TubeShapes());

    private ShapeRegistry() {}

    public static RocketComponentShapes[] side(RocketComponent component, Transformation transformation) {
        return find(component).getShapesSide(component, transformation);
    }

    public static RocketComponentShapes[] back(RocketComponent component, Transformation transformation) {
        return find(component).getShapesBack(component, transformation);
    }

    private static RocketComponentShapeService find(RocketComponent component) {
        for (Class<?> type = component.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            for (var service : SERVICES) {
                if (service.getShapeClass().equals(type)) return service;
            }
        }
        throw new IllegalArgumentException("No suitable shape provider found for component: " + component);
    }
}
