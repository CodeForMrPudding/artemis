package io.artemis.storage;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.function.BiPredicate;

/**
 * Stops the first operation of a kind until the test lets it go on. Unlike the faults of {@link ModelDisk}, it stops
 * before the lock of that disk is taken, so another thread that uses the disk does not wait for that reason.
 */
final class Gate {

    final CountDownLatch reached = new CountDownLatch(1);
    final CountDownLatch goOn = new CountDownLatch(1);
    private final BiPredicate<String, Path> where;
    private volatile boolean isArmed;

    /** @param where the name of a method of {@link Disk} or {@link Disk.File}, and the file or directory */
    Gate(BiPredicate<String, Path> where) {
        this.where = where;
    }

    Gate arm() {
        isArmed = true;
        return this;
    }

    Disk in(Disk disk) {
        return (Disk) Proxy.newProxyInstance(Disk.class.getClassLoader(), new Class<?>[]{Disk.class},
                (proxy, method, arguments) -> {
                    Path path = arguments != null && arguments[0] instanceof Path first ? first : Path.of("");
                    pass(method, path);
                    Object result = call(method, disk, arguments);
                    return !(result instanceof Disk.File file) ? result
                            : Proxy.newProxyInstance(Disk.class.getClassLoader(), new Class<?>[]{Disk.File.class},
                            (p, m, a) -> {
                                pass(m, path);
                                return call(m, file, a);
                            });
                });
    }

    private void pass(Method method, Path path) throws InterruptedException {
        if (isArmed && reached.getCount() > 0 && where.test(method.getName(), path)) {
            reached.countDown();
            goOn.await();
        }
    }

    static Object call(Method method, Object on, Object[] arguments) throws Throwable {
        try {
            return method.invoke(on, arguments);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
