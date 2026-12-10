package com.faforever.server.testutil;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.Delayed;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

@NullMarked
public class ManualScheduledExecutorService implements ScheduledExecutorService, InstantSource {

    private final NavigableMap<Instant, Collection<ScheduledTask<?>>> taskMap = new ConcurrentSkipListMap<>();
    private final ManualInstantSource instantSource;

    public ManualScheduledExecutorService() {
        this(new ManualInstantSource(Instant.EPOCH));
    }

    public ManualScheduledExecutorService(ManualInstantSource instantSource) {
        this.instantSource = instantSource;
    }

    private <V extends @Nullable Object> ScheduledTask<V> addTask(ScheduledTask<V> task) {
        taskMap.computeIfAbsent(task.nextExecution, _ -> new ArrayList<>()).add(task);
        advance(Duration.ZERO);
        return task;
    }

    @Override
    public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
        return schedule(() -> {
            command.run();
            return null;
        }, delay, unit);
    }

    @Override
    public <V extends @Nullable Object> ScheduledFuture<V> schedule(Callable<V> callable, long delay, TimeUnit unit) {
        return addTask(new ScheduledTask<>(callable, instant().plus(delay, unit.toChronoUnit()), null));
    }

    @Override
    public ScheduledFuture<@Nullable Void> scheduleAtFixedRate(Runnable command, long initialDelay, long period,
                                                               TimeUnit unit) {
        return addTask(new ScheduledTask<@Nullable Void>(() -> {
            command.run();
            return null;
        }, instant().plus(initialDelay, unit.toChronoUnit()), Duration.of(period, unit.toChronoUnit())));
    }

    @Override
    public ScheduledFuture<?> scheduleWithFixedDelay(Runnable command, long initialDelay, long delay, TimeUnit unit) {
        return scheduleAtFixedRate(command, initialDelay, delay, unit);
    }

    @Override
    public <T extends @Nullable Object> Future<T> submit(Callable<T> task) {
        return schedule(task, 0, TimeUnit.NANOSECONDS);
    }

    @Override
    public <T extends @Nullable Object> Future<T> submit(Runnable task, T result) {
        return schedule(() -> {
            task.run();
            return result;
        }, 0, TimeUnit.NANOSECONDS);
    }

    @Override
    public Future<?> submit(Runnable task) {
        return schedule(task, 0, TimeUnit.NANOSECONDS);
    }

    @Override
    public void execute(Runnable command) {
        submit(command);
    }

    public void advance(Duration duration) {
        advanceTo(instant().plus(duration));
    }

    public void advanceTo(Instant end) {
        if (end.isBefore(instant())) {
            throw new IllegalArgumentException("Cannot advance time backwards");
        }

        NavigableMap<Instant, Collection<ScheduledTask<?>>> passedTasks = taskMap.headMap(end, true);
        Map.Entry<Instant, Collection<ScheduledTask<?>>> passedEntry;
        while ((passedEntry = passedTasks.pollFirstEntry()) != null) {
            Instant executionTime = passedEntry.getKey();
            instantSource.advanceTo(executionTime);
            passedEntry.getValue().stream().filter(task -> !task.isCancelled()).forEach(passedTask -> {
                passedTask.run();
                if (passedTask.nextExecution.isAfter(executionTime)) {
                    addTask(passedTask);
                }
            });
        }
        instantSource.advanceTo(end);
    }

    @Override
    public void shutdown() {
        throw new UnsupportedOperationException();
    }

    @Override
    public List<Runnable> shutdownNow() {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean isShutdown() {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean isTerminated() {
        return false;
    }

    @Override
    public boolean awaitTermination(long timeout, TimeUnit unit) {
        throw new UnsupportedOperationException();
    }

    @Override
    public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks) {
        throw new UnsupportedOperationException();
    }

    @Override
    public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit) {
        throw new UnsupportedOperationException();
    }

    @Override
    public <T> T invokeAny(Collection<? extends Callable<T>> tasks) {
        throw new UnsupportedOperationException();

    }

    @Override
    public <T> T invokeAny(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Instant instant() {
        return instantSource.instant();
    }

    private class ScheduledTask<T extends @Nullable Object> implements ScheduledFuture<T> {
        private final Callable<T> command;
        private final @Nullable Duration period;
        private Instant nextExecution;
        private boolean done;
        private boolean cancelled;
        private @Nullable Exception failure;
        private @Nullable T result;

        private ScheduledTask(Callable<T> command, Instant nextExecution, @Nullable Duration period) {
            this.command = command;
            this.nextExecution = nextExecution;
            this.period = period;
        }

        @Override
        public long getDelay(TimeUnit unit) {
            Duration delay = Duration.between(instant(), nextExecution);
            if (delay.isPositive()) {
                return unit.convert(delay);
            } else {
                return 0;
            }
        }

        @Override
        public int compareTo(Delayed o) {
            return Long.compare(getDelay(TimeUnit.NANOSECONDS), o.getDelay(TimeUnit.NANOSECONDS));
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            cancelled = true;
            return !done;
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }

        @Override
        public boolean isDone() {
            return done || cancelled;
        }

        @Override
        public @Nullable T get() throws ExecutionException {
            if (isCancelled()) {
                throw new CancellationException();
            }
            if (!isDone()) {
                throw new UnsupportedOperationException();
            }
            if (failure != null) {
                throw new ExecutionException(failure);
            }
            return result;
        }

        @Override
        public @Nullable T get(long timeout, TimeUnit unit) throws ExecutionException {
            return get();
        }

        private void run() {
            if (isCancelled()) {
                throw new IllegalStateException();
            }

            try {
                result = command.call();
            } catch (Exception e) {
                failure = e;
            } finally {
                done = failure == null && period == null;
                if (period != null) {
                    nextExecution = nextExecution.plus(period);
                }
            }
        }
    }
}
