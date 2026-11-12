import { BrowserRouter, Navigate, Route, Routes, useLocation } from 'react-router-dom';
import { useCallback } from 'react';
import { Layout, Menu, Button, Space, Tag, Typography } from 'antd';
import {
  DashboardOutlined,
  DesktopOutlined,
  ScheduleOutlined,
  PlayCircleOutlined,
  KeyOutlined,
  SettingOutlined,
  LogoutOutlined,
} from '@ant-design/icons';
import { clearJwt, getJwt } from './api';
import LoginPage from './pages/Login';
import DashboardPage from './pages/Dashboard';
import ChannelsPage from './pages/Channels';
import EpgPage from './pages/Epg';
import SessionsPage from './pages/Sessions';
import TokensPage from './pages/Tokens';
import SettingsPage from './pages/Settings';

const { Header, Sider, Content } = Layout;

function RequireAuth({ children }: { children: JSX.Element }) {
  const location = useLocation();
  if (!getJwt()) return <Navigate to="/login" state={{ from: location }} replace />;
  return children;
}

const menuItems = [
  { key: '/', icon: <DashboardOutlined />, label: '仪表盘' },
  { key: '/channels', icon: <DesktopOutlined />, label: '频道管理' },
  { key: '/epg', icon: <ScheduleOutlined />, label: '节目单' },
  { key: '/sessions', icon: <PlayCircleOutlined />, label: '播放会话' },
  { key: '/tokens', icon: <KeyOutlined />, label: '设备令牌' },
  { key: '/settings', icon: <SettingOutlined />, label: '系统设置' },
];

function Shell({ children }: { children: JSX.Element }) {
  const location = useLocation();
  const logout = useCallback(() => {
    clearJwt();
    window.location.assign('/login');
  }, []);

  return (
    <Layout style={{ minHeight: '100vh' }}>
      <Sider theme="dark" width={208}>
        <div style={{ padding: '18px 16px', display: 'flex', alignItems: 'center', gap: 8 }}>
          <DesktopOutlined style={{ color: '#1677ff', fontSize: 22 }} />
          <Typography.Text strong style={{ color: '#fff', fontSize: 16 }}>
            IPTV Center
          </Typography.Text>
        </div>
        <Menu
          theme="dark"
          mode="inline"
          selectedKeys={[location.pathname]}
          items={menuItems}
          onClick={({ key }) => window.location.assign(key)}
        />
      </Sider>
      <Layout>
        <Header
          style={{
            background: '#fff',
            padding: '0 24px',
            display: 'flex',
            justifyContent: 'space-between',
            alignItems: 'center',
            borderBottom: '1px solid #f0f0f0',
          }}
        >
          <Space>
            <Tag color="blue">视频 / 直播服务中心</Tag>
          </Space>
          <Button icon={<LogoutOutlined />} type="text" onClick={logout}>
            退出登录
          </Button>
        </Header>
        <Content style={{ padding: 24 }}>{children}</Content>
      </Layout>
    </Layout>
  );
}

export default function App() {
  return (
    <BrowserRouter>
      <Routes>
        <Route path="/login" element={<LoginPage />} />
        <Route
          path="/"
          element={
            <RequireAuth>
              <Shell>
                <DashboardPage />
              </Shell>
            </RequireAuth>
          }
        />
        <Route
          path="/channels"
          element={
            <RequireAuth>
              <Shell>
                <ChannelsPage />
              </Shell>
            </RequireAuth>
          }
        />
        <Route
          path="/epg"
          element={
            <RequireAuth>
              <Shell>
                <EpgPage />
              </Shell>
            </RequireAuth>
          }
        />
        <Route
          path="/sessions"
          element={
            <RequireAuth>
              <Shell>
                <SessionsPage />
              </Shell>
            </RequireAuth>
          }
        />
        <Route
          path="/tokens"
          element={
            <RequireAuth>
              <Shell>
                <TokensPage />
              </Shell>
            </RequireAuth>
          }
        />
        <Route
          path="/settings"
          element={
            <RequireAuth>
              <Shell>
                <SettingsPage />
              </Shell>
            </RequireAuth>
          }
        />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Routes>
    </BrowserRouter>
  );
}
