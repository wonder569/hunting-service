/**
 * 原生 Chrome DevTools Protocol 驱动封装（无 Selenium / chromedriver 依赖）。
 *
 * <ul>
 *   <li>{@link com.rfkj.huntingnode.cdpsdk.CdpConnection}：WebSocket JSON-RPC 通道与事件订阅</li>
 *   <li>{@link com.rfkj.huntingnode.cdpsdk.ChromeBrowser}：Chrome 进程启动、页面/标签页/输入/JS 执行等高层操作</li>
 *   <li>{@link com.rfkj.huntingnode.cdpsdk.CdpException}：CDP 通信与命令异常</li>
 * </ul>
 *
 * <p>业务侧（连接池、会话锁、脚本白名单、网络监测）位于 {@code com.rfkj.huntingnode.runtime} 及其子包（browser / policy / operate / artifact / groovy）。</p>
 */
package com.rfkj.huntingnode.cdpsdk;
