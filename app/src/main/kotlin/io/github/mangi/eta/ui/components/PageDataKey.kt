package io.github.mangi.eta.ui.components

/** 异步准备按不可变输入的引用切换，避免在首帧比较整张目录。 */
internal class PageDataKey(private val value: Any?) {
    override fun equals(other: Any?): Boolean = other is PageDataKey && value === other.value
    override fun hashCode(): Int = System.identityHashCode(value)
}
