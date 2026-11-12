import { useCallback, useEffect, useState } from 'react';
import {
  Card,
  Col,
  Row,
  Statistic,
  Typography,
  Button,
  Space,
  Tag,
  Alert,
  List,
  Progress,
  App,
} from 'antd';
import {
  DesktopOutlined,
  ScheduleOutlined,
  PlayCircleOutlined,
  KeyOutlined,
  SyncOutlined,
  ReloadOutlined,
} from '@ant-design/icons';
import dayjs from 'dayjs';
import { api, Overview } from '../api';

export default function DashboardPage() {
  const [data, setData] = useState<Overview | null>(null);
  const [syncing, setSyncing] = useState(false);
  const { message } = App.useApp();

  const load = useCallback(async () => {
    try {
      setData(await api<Overview>('/api/admin/overview'));
    } catch (e) {
      message.error((e as Error).message);
    }
  }, [message]);

  useEffect(() => {
    load();
    const t = setInterval(load, 5000);
    return () => clearInterval(t);
  }, [load]);

  const syncNow = async () => {
    setSyncing(true);
    try {
      await api('/api/admin/sync', { method: 'POST' });
      message.success('已触发同步，后台执行中');
    } catch (e) {
      message.error((e as Error).message);
    } finally {
      setSyncing(false);
    }
  };

  if (!data) return null;

  const days = Object.entries(data.epgCoverage)
    .sort(([a], [b]) => (a < b ? -1 : 1))
    .slice(-10);
  const maxCount = Math.max(1, ...days.map(([, n]) => n));

  return (
    <Space direction="vertical" size="middle" style={{ width: '100%' }}>
      <Row gutter={16}>
        <Col xs={12} md={6}>
          <Card>
            <Statistic
              title="频道（启用 / 总数）"
              value={data.channels.enabled}
              suffix={`/ ${data.channels.total}`}
              prefix={<DesktopOutlined />}
            />
          </Card>
        </Col>
        <Col xs={12} md={6}>
          <Card>
            <Statistic
              title="今日节目单覆盖"
              value={data.epgToday}
              suffix="个频道"
              prefix={<ScheduleOutlined />}
            />
          </Card>
        </Col>
        <Col xs={12} md={6}>
          <Card>
            <Statistic
              title="活跃播放会话"
              value={data.sessions.length}
              prefix={<PlayCircleOutlined />}
            />
          </Card>
        </Col>
        <Col xs={12} md={6}>
          <Card>
            <Statistic title="设备令牌" value={data.tokens} prefix={<KeyOutlined />} />
          </Card>
        </Col>
      </Row>

      <Row gutter={16}>
        <Col xs={24} md={12}>
          <Card
            title="数据同步"
            extra={
              <Button
                icon={<SyncOutlined spin={data.sync.running || syncing} />}
                onClick={syncNow}
                loading={syncing}
              >
                立即同步
              </Button>
            }
          >
            <Space direction="vertical" style={{ width: '100%' }}>
              <Space wrap>
                <Tag color={data.sync.running ? 'processing' : 'default'}>
                  {data.sync.running ? '同步中' : '空闲'}
                </Tag>
                <Tag color={data.sync.lastSuccess ? 'success' : 'warning'}>
                  {data.sync.lastSuccess
                    ? `上次成功 ${dayjs(data.sync.lastSuccess).format('MM-DD HH:mm:ss')}`
                    : '尚未成功同步'}
                </Tag>
                <Typography.Text type="secondary">
                  频道 {data.sync.channelsSynced} · EPG 天数 {data.sync.epgDaysSynced}
                </Typography.Text>
              </Space>
              {data.sync.errors.length > 0 && (
                <Alert
                  type="warning"
                  showIcon
                  message={`${data.sync.errors.length} 个频道节目单拉取失败（多为上游无数据）`}
                  description={
                    <List
                      size="small"
                      dataSource={data.sync.errors.slice(0, 3)}
                      renderItem={(item) => (
                        <Typography.Text type="secondary" style={{ fontSize: 12 }} ellipsis>
                          {item}
                        </Typography.Text>
                      )}
                    />
                  }
                />
              )}
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                版本 {data.version} · 构建于 {data.buildDate}
              </Typography.Text>
            </Space>
          </Card>
        </Col>
        <Col xs={24} md={12}>
          <Card title="EPG 覆盖（近 10 天）">
            {days.length === 0 ? (
              <Typography.Text type="secondary">暂无数据，请先触发同步</Typography.Text>
            ) : (
              days.map(([date, count]) => (
                <div key={date} style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 4 }}>
                  <Typography.Text style={{ width: 90, fontSize: 12 }} type="secondary">
                    {date}
                  </Typography.Text>
                  <Progress
                    percent={(count / maxCount) * 100}
                    showInfo={false}
                    size="small"
                    style={{ flex: 1, margin: 0 }}
                  />
                  <Typography.Text style={{ width: 60, fontSize: 12, textAlign: 'right' }}>
                    {count}
                  </Typography.Text>
                </div>
              ))
            )}
            <Button style={{ marginTop: 12 }} icon={<ReloadOutlined />} onClick={load}>
              刷新
            </Button>
          </Card>
        </Col>
      </Row>
    </Space>
  );
}
