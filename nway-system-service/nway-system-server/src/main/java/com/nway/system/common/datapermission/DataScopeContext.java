package com.nway.system.common.datapermission;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Supplier;

/**
 * 数据权限上下文：ThreadLocal + 栈，支持嵌套覆盖、忽略、绕过与清理。
 * <p>
 * {@code null} 表示未绑定（未包裹任何 {@code withPermissions} / {@code ignorePermissions}），
 * 注解策略按 fail-closed 处理；{@link ResolvedDataScope#ignore()} 表示显式放行，
 * 只跳过数据权限，不影响租户隔离。
 */
public final class DataScopeContext {

    private static final ThreadLocal<ResolvedDataScope> CURRENT = new ThreadLocal<>();
    private static final ThreadLocal<Deque<ResolvedDataScope>> STACK = new ThreadLocal<>();

    private DataScopeContext() {
    }

    /** 当前绑定；null 表示未绑定 */
    public static ResolvedDataScope current() {
        return CURRENT.get();
    }

    /** 压栈并绑定新范围（若旧值非空则保存，供 pop 恢复） */
    public static void push(ResolvedDataScope scope) {
        ResolvedDataScope previous = CURRENT.get();
        if (previous != null) {
            stack().push(previous);
        }
        CURRENT.set(scope);
    }

    /** 恢复上一个范围；没有历史则移除 */
    public static void pop() {
        Deque<ResolvedDataScope> stack = STACK.get();
        ResolvedDataScope previous = stack == null ? null : stack.poll();
        if (previous == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(previous);
        }
        if (stack != null && stack.isEmpty()) {
            STACK.remove();
        }
    }

    /** 以指定范围执行（try/finally 保证恢复） */
    public static <R> R run(ResolvedDataScope scope, Supplier<R> action) {
        push(scope);
        try {
            return action.get();
        } finally {
            pop();
        }
    }

    /** 以指定范围执行（try/finally 保证恢复） */
    public static void run(ResolvedDataScope scope, Runnable action) {
        push(scope);
        try {
            action.run();
        } finally {
            pop();
        }
    }

    /** 显式忽略数据权限（仅跳过数据权限，不影响租户隔离） */
    public static <R> R bypass(Supplier<R> action) {
        return run(ResolvedDataScope.ignore(), action);
    }

    /** 显式忽略数据权限（仅跳过数据权限，不影响租户隔离） */
    public static void bypass(Runnable action) {
        run(ResolvedDataScope.ignore(), action);
    }

    /** 请求/线程结束清理，防止线程池复用串数据 */
    public static void clear() {
        CURRENT.remove();
        STACK.remove();
    }

    private static Deque<ResolvedDataScope> stack() {
        Deque<ResolvedDataScope> deque = STACK.get();
        if (deque == null) {
            deque = new ArrayDeque<>();
            STACK.set(deque);
        }
        return deque;
    }
}
