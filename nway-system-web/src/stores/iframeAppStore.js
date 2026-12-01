import { defineStore } from 'pinia';
import { useCurrentPageStore } from '@/stores/menuStore'

export const useIframeAppStore = defineStore('iframeApp', {
  state: () => {
    return {
      iframeList: [],
      // 正在等待 load 事件的子应用 host：打开菜单时登记、iframe load 后移除。
      // current.vue 据此展示内容区等待遮罩，避免 iframe 加载期间显示空白帧。
      loadingHosts: [],
      // 当前展示的 iframe 所在 host：load 完成后只有它需要显示并校正尺寸
      activeHost: '',
    }
  },
  actions: {
    open(menu, iframeName) {

      console.log('打开iframe', menu);

      // 添加参数检查，这是必要的修改
      if (!menu || !menu.host) {
        console.warn('Invalid menu provided to iframeAppStore.open');
        return;
      }

      this.activeHost = menu.host

      let iframe = this.iframeList.find(item => item.dataset.host === menu.host)
      if (!iframe) {

        iframe = document.createElement('iframe')
        iframe.src = menu.host
        // 添加默认值，防止name为undefined
        iframe.name = menu.name || 'iframe_' + Date.now()
        iframe.id = menu.name || 'iframe_' + Date.now()
        // 菜单 host 原样记录（src 属性会被浏览器补全/规范化，含 query、hash 时不便精确匹配）
        iframe.dataset.host = menu.host
        // 加载完成前保持隐藏：未就绪的 iframe 显示的是空白帧，统一由内容区等待遮罩兜底
        iframe.style.cssText = 'border: none;display: none;'
        // 提取具名函数，确保添加和移除使用同一引用
        const onLoad = () => {
          iframe.dataset.loaded = '1'
          this.markLoaded(menu.host)
          // 加载期间可能已切到其它页签：仅当前展示的 iframe 需要显示并校正尺寸
          if (this.activeHost === menu.host) {
            this.adjustIframe(iframe.id)
          }
        }
        iframe.addEventListener('load', onLoad)
        iframe._loadHandler = onLoad
        // 保存引用以便后续移除
        iframe._resizeHandler = () => this.adjustIframe(iframe.id)
        window.addEventListener('resize', iframe._resizeHandler);

        this.iframeList.push(iframe)
        this.loadingHosts.push(menu.host)
      } else {
        console.log('本页面已打开', iframe);
      }

      this.iframeList.forEach(f => {
        if (f === iframe) {
          const container = document.getElementById(iframeName || "currentMainIframe");
          if (container && !container.contains(iframe)) {
            console.log('页面未包含所需iframe', iframe);
            container.appendChild(iframe);
          }
          // 已加载过的 iframe 直接展示；首次加载中的保持隐藏，由 load 事件驱动显示
          if (iframe.dataset.loaded === '1') {
            this.adjustIframe(iframe.id)
          }
        } else {
          f.style.display = 'none'
        }
      });
    },

    /** iframe load 完成后解除该 host 的加载等待状态 */
    markLoaded(host) {
      this.loadingHosts = this.loadingHosts.filter(item => item !== host)
    },

    adjustIframe(iframeId) {

      const { showIndex } = useCurrentPageStore()
      var ifm = document.getElementById(iframeId)
      if (!ifm) { return }
      // 仅当前展示且已加载完成的 iframe 才显示，避免 resize 时把后台/未就绪的 iframe 重新显示出来
      if (ifm.dataset.loaded !== '1' || this.activeHost !== ifm.dataset.host) { return }
      ifm.height = document.documentElement.clientHeight - (showIndex ? 43 : 5)
      ifm.width = document.documentElement.clientWidth - 1
      ifm.style.cssText = 'border: none;display: block;'
    },
    destroyIframe(url) {

      // url 为 buildApp 处理后的 host（与 open() 时记录的 dataset.host 一致，已去除 query）
      // host 可能带 query，故按前缀匹配
      const index = this.iframeList.findIndex(item => item.dataset.host && item.dataset.host.startsWith(url));
      if (index === -1) {
        console.warn('找不到 iframe:', url);
        return
      };

      let iframe = this.iframeList.splice(index, 1)[0];
      if (iframe._loadHandler) {
        iframe.removeEventListener('load', iframe._loadHandler);
      }
      if (iframe._resizeHandler) {
        window.removeEventListener('resize', iframe._resizeHandler);
      }

      // 未加载完成即被关闭：同步移除等待状态，否则遮罩会一直停留在已关闭的 host 上
      this.loadingHosts = this.loadingHosts.filter(item => !item.startsWith(url))
      if (this.activeHost && this.activeHost.startsWith(url)) {
        this.activeHost = ''
      }

      try {
        if (iframe.src && !iframe.contentWindow.closed) {
          iframe.contentWindow.close();
        }
      } catch (e) {
        console.warn('无法访问 iframe 内容:', e);
      }

      iframe.src = '';
      if (iframe.parentNode) {
        iframe.parentNode.removeChild(iframe);
      }
    }
  }
})
