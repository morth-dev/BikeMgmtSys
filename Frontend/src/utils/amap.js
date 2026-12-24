/**
 * 高德地图 JS API 2.0 加载器
 * <p>
 * 为什么动态加载脚本而不用 npm 包：
 * 1. 高德官方推荐直接用 <script> 引入 JS API，npm 上的 @amap/amap-jsapi-loader
 *    本质上也是动态注入脚本，新增依赖还要过一次下载；
 * 2. Key 与安全密钥通过 Vite 环境变量（Frontend/.env.local）注入，
 *    不写死在代码里，便于换 Key 与避免把凭证提交进 Git。
 * <p>
 * 环境变量：
 * - VITE_AMAP_KEY             高德 Web 端（JS API）Key，必填
 * - VITE_AMAP_SECURITY_CODE   JS API 2.0 安全密钥 securityJsCode，可选但通常需要
 */
const SCRIPT_ID = 'amap-jsapi-script'
const LOAD_TIMEOUT_MS = 15000

/** 只加载一次：模块级缓存加载中的 Promise */
let loadingPromise = null

/**
 * 读取当前环境的高德配置
 * @returns {{ key: string, securityCode: string, configured: boolean }}
 */
export function getAmapConfig() {
  const key = String(import.meta.env.VITE_AMAP_KEY || '').trim()
  const securityCode = String(import.meta.env.VITE_AMAP_SECURITY_CODE || '').trim()
  return { key, securityCode, configured: Boolean(key) }
}

/**
 * 加载高德地图 JS API 2.0，成功后返回 window.AMap
 * @returns {Promise<any>} 已加载的 AMap 命名空间
 */
export function loadAMap() {
  const { key, securityCode } = getAmapConfig()

  if (!key) {
    return Promise.reject(
      new Error('未配置高德地图 Key：请在 Frontend/.env.local 中填写 VITE_AMAP_KEY 后重启前端')
    )
  }

  if (window.AMap) {
    return Promise.resolve(window.AMap)
  }

  if (loadingPromise) {
    return loadingPromise
  }

  loadingPromise = new Promise((resolve, reject) => {
    // JS API 2.0 要求安全密钥在脚本加载前挂到全局，否则会报 INVALID_USER_SCODE
    if (securityCode) {
      window._AMapSecurityConfig = {
        ...(window._AMapSecurityConfig || {}),
        securityJsCode: securityCode
      }
    }

    const finish = (error) => {
      window.clearTimeout(timer)
      loadingPromise = null
      if (error) {
        reject(error)
      } else if (window.AMap) {
        resolve(window.AMap)
      } else {
        reject(new Error('高德地图脚本已加载，但未初始化 AMap'))
      }
    }

    const timer = window.setTimeout(
      () => finish(new Error('高德地图脚本加载超时，请检查网络或 Key 是否有效')),
      LOAD_TIMEOUT_MS
    )

    let script = document.getElementById(SCRIPT_ID)
    if (script) {
      script.addEventListener('load', () => finish(), { once: true })
      script.addEventListener(
        'error',
        () => finish(new Error('高德地图脚本加载失败，请检查网络或 Key 是否有效')),
        { once: true }
      )
      return
    }

    script = document.createElement('script')
    script.id = SCRIPT_ID
    script.async = true
    script.src =
      'https://webapi.amap.com/maps?v=2.0' +
      `&key=${encodeURIComponent(key)}` +
      '&plugin=AMap.Scale,AMap.ToolBar'
    script.addEventListener('load', () => finish(), { once: true })
    script.addEventListener(
      'error',
      () => finish(new Error('高德地图脚本加载失败，请检查网络或 Key 是否有效')),
      { once: true }
    )
    document.head.appendChild(script)
  })

  return loadingPromise
}
