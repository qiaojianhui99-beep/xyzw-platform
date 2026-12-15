import { Button } from 'antd'

// S3 Spike：验证 antd 6 在 React 19 下无需兼容补丁即可正常渲染
function App() {
  return (
    <div style={{ display: 'grid', placeItems: 'center', minHeight: '100vh' }}>
      <div style={{ textAlign: 'center' }}>
        <h1>xyzw-helper-v2</h1>
        <p>Scaffold Spike · React 19 + Vite 8 + antd 6</p>
        <Button type="primary" onClick={() => alert('antd 6 / React 19 OK')}>
          antd 兼容性验证按钮
        </Button>
      </div>
    </div>
  )
}

export default App
