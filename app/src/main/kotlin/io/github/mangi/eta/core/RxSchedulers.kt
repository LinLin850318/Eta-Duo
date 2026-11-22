package io.github.mangi.eta.core

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.core.Maybe
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.rx3.rxCompletable
import kotlinx.coroutines.rx3.rxMaybe
import kotlinx.coroutines.rx3.rxSingle

/**
 * ReactiveX(RxJava3) 统一调度入口。
 *
 * 约定：订阅在 [io] 上执行（CPU/IO 密集的音源聚合、队列、磁盘与网络回调），
 * 观察在 [main] 上回调 UI；与既有 Kotlin 协程链路共存，不做强制迁移。
 */
object RxSchedulers {
    /** 后台 IO/计算调度。 */
    val io: Scheduler get() = Schedulers.io()

    /** 主线程调度（RxAndroid）。 */
    val main: Scheduler get() = AndroidSchedulers.mainThread()
}

/** 页面/作用域共享的订阅容器，销毁时统一 clear。 */
class RxScope {
    val disposables = CompositeDisposable()

    fun clear() = disposables.clear()

    fun dispose() = disposables.dispose()
}

fun <T> Observable<T>.subscribeOnIo(scope: RxScope): Observable<T> =
    subscribeOn(RxSchedulers.io()).observeOn(RxSchedulers.mainThread())
        .also { scope.disposables.add(it.subscribe({}, { it.printStackTrace() })) }

fun <T> Flowable<T>.subscribeOnIo(scope: RxScope): Flowable<T> =
    subscribeOn(RxSchedulers.io()).observeOn(RxSchedulers.mainThread())
        .also { scope.disposables.add(it.subscribe({}, { it.printStackTrace() })) }

fun <T> Single<T>.subscribeOnIo(scope: RxScope): Single<T> =
    subscribeOn(RxSchedulers.io()).observeOn(RxSchedulers.mainThread())
        .also { scope.disposables.add(it.subscribe({}, { it.printStackTrace() })) }

fun <T> Maybe<T>.subscribeOnIo(scope: RxScope): Maybe<T> =
    subscribeOn(RxSchedulers.io()).observeOn(RxSchedulers.mainThread())
        .also { scope.disposables.add(it.subscribe({}, {}, { })) }

fun Completable.subscribeOnIo(scope: RxScope): Completable =
    subscribeOn(RxSchedulers.io()).observeOn(RxSchedulers.mainThread())
        .also { scope.disposables.add(it.subscribe({}, { it.printStackTrace() })) }

/**
 * 把挂起函数包装成 [Single]：协程体在 [Dispatchers.IO] 执行，结果回到主线程观察。
 * 供仓库层把既有 suspend 数据链路暴露为响应式入口，不改动原 suspend 签名。
 */
fun <T> rxSingleIo(block: suspend () -> T): Single<T> =
    rxSingle(Dispatchers.IO) { block() }
        .observeOn(RxSchedulers.mainThread())

/** 把无返回值挂起函数包装成 [Completable]：IO 执行，主线程回调完成/异常。 */
fun rxCompletableIo(block: suspend () -> Unit): Completable =
    rxCompletable(Dispatchers.IO) { block() }
        .observeOn(RxSchedulers.mainThread())

/** 把可空返回的挂起函数包装成 [Maybe]：IO 执行，主线程回调；结果为 null 时走 onComplete。 */
fun <T> rxMaybeIo(block: suspend () -> T?): Maybe<T> =
    rxMaybe(Dispatchers.IO) { block() }
        .observeOn(RxSchedulers.mainThread())

/** 带成功/失败回调的 [Single] 订阅，并挂到 [scope] 统一回收。 */
fun <T> Single<T>.subscribeIo(
    scope: RxScope,
    onSuccess: (T) -> Unit,
    onError: (Throwable) -> Unit = { it.printStackTrace() }
) {
    scope.disposables.add(
        subscribeOn(RxSchedulers.io())
            .observeOn(RxSchedulers.mainThread())
            .subscribe(onSuccess, onError)
    )
}
