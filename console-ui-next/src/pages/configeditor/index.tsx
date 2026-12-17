import { useCallback, useEffect, useMemo, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { ArrowLeft, ChevronDown, SlidersHorizontal } from 'lucide-react';

import { configApi } from '@/api/config';
import { useNamespaceStore } from '@/stores/namespace-store';
import { MAX_VISIBLE_DUPLICATE_KEYS, findDuplicateKeys } from '@/lib/config-duplicate-key';
import { MonacoEditor } from '@/components/config/MonacoEditor';
import { DiffEditor } from '@/components/config/DiffEditor';
import { ConfigTagsInput } from '@/components/config/ConfigTagsInput';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import {
  Collapsible,
  CollapsibleContent,
  CollapsibleTrigger,
} from '@/components/ui/collapsible';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { CONFIG_TYPES, type ConfigType, type ConfigBetaInfo, type Config } from '@/types/config';

interface ConfigEditorSnapshot {
  dataId: string;
  groupName: string;
  content: string;
  desc: string;
  appName: string;
  configTags: string;
  type: ConfigType;
}

const isSameConfigEditorSnapshot = (
  current: ConfigEditorSnapshot,
  loaded: ConfigEditorSnapshot,
) => current.dataId === loaded.dataId
  && current.groupName === loaded.groupName
  && current.content === loaded.content
  && current.desc === loaded.desc
  && current.appName === loaded.appName
  && current.configTags === loaded.configTags
  && current.type === loaded.type;

const getConfigurationManagementPath = (namespaceId: string) => {
  const params = new URLSearchParams();
  if (namespaceId) {
    params.set('namespace', namespaceId);
  }
  const query = params.toString();
  return query ? `/configurationManagement?${query}` : '/configurationManagement';
};

const isConfigLoadAuthFailure = (error: unknown) => {
  const status = (error as { response?: { status?: number } }).response?.status;
  return status === 401 || status === 403;
};

export default function ConfigEditorPage() {
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const { t } = useTranslation();
  const { currentNamespace, setNamespaceChangeGuard } = useNamespaceStore();

  const [loading, setLoading] = useState(false);
  const [publishing, setPublishing] = useState(false);

  // Form fields
  const [dataId, setDataId] = useState('');
  const [groupName, setGroupName] = useState('');
  const [content, setContent] = useState('');
  const [desc, setDesc] = useState('');
  const [changeMessage, setChangeMessage] = useState('');
  const [appName, setAppName] = useState('');
  const [configTags, setConfigTags] = useState('');
  const [type, setType] = useState<ConfigType>('text');
  const [advancedOpen, setAdvancedOpen] = useState(false);

  // Beta state
  const [activeTab, setActiveTab] = useState('production');
  const [betaContent, setBetaContent] = useState('');
  const [betaIps, setBetaIps] = useState('');
  const [betaExists, setBetaExists] = useState(false);
  const [betaLoading, setBetaLoading] = useState(false);
  const [betaPublishing, setBetaPublishing] = useState(false);
  const [stopBetaDialogOpen, setStopBetaDialogOpen] = useState(false);
  const [loadedSnapshot, setLoadedSnapshot] = useState<ConfigEditorSnapshot | null>(null);
  const [publishConfirmOpen, setPublishConfirmOpen] = useState(false);
  const [duplicateKeys, setDuplicateKeys] = useState<string[]>([]);
  const [duplicateDialogOpen, setDuplicateDialogOpen] = useState(false);
  const [duplicateSource, setDuplicateSource] = useState<'production' | 'beta' | null>(null);

  const urlDataId = searchParams.get('dataId') || '';
  const urlGroup = searchParams.get('group') || '';
  const urlNamespace = searchParams.get('namespace') || currentNamespace;
  const isEditing = !!(urlDataId && urlGroup);

  const currentSnapshot = useMemo<ConfigEditorSnapshot>(() => ({
    dataId,
    groupName,
    content,
    desc,
    appName,
    configTags,
    type,
  }), [appName, configTags, content, dataId, desc, groupName, type]);

  const hasUnsavedChanges = loadedSnapshot !== null
    && (!isSameConfigEditorSnapshot(currentSnapshot, loadedSnapshot) || changeMessage.length > 0);

  const clearEditorState = useCallback(() => {
    setDataId('');
    setGroupName('');
    setContent('');
    setDesc('');
    setChangeMessage('');
    setAppName('');
    setConfigTags('');
    setType('text');
    setAdvancedOpen(false);
    setActiveTab('production');
    setBetaContent('');
    setBetaIps('');
    setBetaExists(false);
    setBetaLoading(false);
    setStopBetaDialogOpen(false);
    setLoadedSnapshot(null);
    setPublishConfirmOpen(false);
    setDuplicateKeys([]);
    setDuplicateDialogOpen(false);
    setDuplicateSource(null);
  }, []);

  const redirectToConfigList = useCallback((showMissingMessage = false) => {
    clearEditorState();
    if (showMissingMessage) {
      toast.error(t('config.notFoundInNamespace'));
    }
    navigate(getConfigurationManagementPath(urlNamespace), { replace: true });
  }, [clearEditorState, navigate, t, urlNamespace]);

  const loadConfig = useCallback(async () => {
    setLoading(true);
    try {
      const result = await configApi.get({
        dataId: urlDataId,
        groupName: urlGroup,
        namespaceId: urlNamespace,
      });
      // Response interceptor already unwraps response.data
      const config = (result as unknown as { data: Config }).data;
      if (config) {
        const nextSnapshot: ConfigEditorSnapshot = {
          dataId: config.dataId,
          groupName: config.groupName,
          content: config.content || '',
          desc: config.desc || '',
          appName: config.appName || '',
          configTags: config.configTags || '',
          type: config.type || 'text',
        };
        setDataId(nextSnapshot.dataId);
        setGroupName(nextSnapshot.groupName);
        setContent(nextSnapshot.content);
        setDesc(nextSnapshot.desc);
        setChangeMessage('');
        setAppName(nextSnapshot.appName);
        setConfigTags(nextSnapshot.configTags);
        setType(nextSnapshot.type);
        setActiveTab('production');
        setBetaContent('');
        setBetaIps('');
        setBetaExists(false);
        setLoadedSnapshot(nextSnapshot);
      } else {
        redirectToConfigList(true);
      }
    } catch (error) {
      if (isConfigLoadAuthFailure(error)) {
        clearEditorState();
        return;
      }
      redirectToConfigList();
    } finally {
      setLoading(false);
    }
  }, [clearEditorState, redirectToConfigList, urlDataId, urlGroup, urlNamespace]);

  useEffect(() => {
    if (urlDataId && urlGroup) {
      loadConfig();
    }
  }, [loadConfig, urlDataId, urlGroup]);

  useEffect(() => {
    if (!isEditing) {
      setNamespaceChangeGuard(null);
      return () => setNamespaceChangeGuard(null);
    }

    setNamespaceChangeGuard(() => {
      if (!hasUnsavedChanges) {
        return true;
      }
      return window.confirm(t('config.unsavedNamespaceSwitchConfirm'));
    });
    return () => setNamespaceChangeGuard(null);
  }, [hasUnsavedChanges, isEditing, setNamespaceChangeGuard, t]);

  const loadBeta = async () => {
    setBetaLoading(true);
    try {
      const response = await configApi.getBeta({
        dataId: urlDataId,
        groupName: urlGroup,
        namespaceId: urlNamespace,
      });
      const result = response as unknown as { data: ConfigBetaInfo };
      if (result.data) {
        setBetaExists(true);
        setBetaContent(result.data.content || '');
        // Parse grayRule to get IPs
        try {
          const rule = JSON.parse(result.data.grayRule || '{}');
          setBetaIps(rule.expr || '');
        } catch {
          setBetaIps('');
        }
      }
    } catch {
      // 404 means no beta config - that's ok
      setBetaExists(false);
      setBetaContent(content); // Pre-fill with production content
      setBetaIps('');
    } finally {
      setBetaLoading(false);
    }
  };

  const handleTabChange = (tab: string) => {
    setActiveTab(tab);
    if (tab === 'beta' && isEditing) {
      loadBeta();
    }
  };

  const handleBack = () => {
    navigate(`/configdetail?dataId=${encodeURIComponent(urlDataId)}&group=${encodeURIComponent(urlGroup)}&namespace=${encodeURIComponent(urlNamespace)}`);
  };

  const handleCancel = () => {
    navigate(`/configdetail?dataId=${encodeURIComponent(urlDataId)}&group=${encodeURIComponent(urlGroup)}&namespace=${encodeURIComponent(urlNamespace)}`);
  };

  const publishConfig = async () => {
    setPublishing(true);
    try {
      await configApi.publish({
        dataId,
        groupName,
        content,
        desc,
        ...(isEditing ? { changeMessage } : {}),
        configTags,
        type,
        appName,
        namespaceId: urlNamespace,
      });
      setChangeMessage('');
      toast.success(t('config.publishSuccess'));
      setPublishConfirmOpen(false);
      navigate(`/configdetail?dataId=${encodeURIComponent(dataId)}&group=${encodeURIComponent(groupName)}&namespace=${encodeURIComponent(urlNamespace)}`);
    } catch {
      toast.error(t('config.publishFailed'));
    } finally {
      setPublishing(false);
    }
  };

  const openPublishFlow = () => {
    if (isEditing && loadedSnapshot && loadedSnapshot.content !== content) {
      setPublishConfirmOpen(true);
      return;
    }
    void publishConfig();
  };

  const continueAfterDuplicateWarning = () => {
    setDuplicateDialogOpen(false);
    if (duplicateSource === 'beta') {
      void publishBeta();
    } else {
      openPublishFlow();
    }
  };

  const handleSubmit = () => {
    if (!content.trim()) {
      toast.error(t('config.contentRequired'));
      return;
    }

    const duplicates = findDuplicateKeys(content, type);
    if (duplicates.length > 0) {
      setDuplicateKeys(duplicates);
      setDuplicateSource('production');
      setDuplicateDialogOpen(true);
      return;
    }

    openPublishFlow();
  };

  const publishBeta = async () => {
    setBetaPublishing(true);
    try {
      await configApi.publishBeta(
        {
          dataId,
          groupName,
          content: betaContent,
          desc,
          configTags,
          type,
          appName,
          namespaceId: urlNamespace,
        },
        betaIps.trim()
      );
      toast.success(t('config.betaPublishSuccess'));
      setBetaExists(true);
    } catch {
      // Error toast handled by interceptor
    } finally {
      setBetaPublishing(false);
    }
  };

  const handleBetaPublish = () => {
    if (!betaContent.trim()) {
      toast.error(t('config.contentRequired'));
      return;
    }
    if (!betaIps.trim()) {
      toast.error(t('config.betaIpsPlaceholder'));
      return;
    }

    const duplicates = findDuplicateKeys(betaContent, type);
    if (duplicates.length > 0) {
      setDuplicateKeys(duplicates);
      setDuplicateSource('beta');
      setDuplicateDialogOpen(true);
      return;
    }

    void publishBeta();
  };

  const handleStopBeta = async () => {
    try {
      await configApi.stopBeta({
        dataId: urlDataId,
        groupName: urlGroup,
        namespaceId: urlNamespace,
      });
      toast.success(t('config.betaStopSuccess'));
      setBetaExists(false);
      setBetaContent(content);
      setBetaIps('');
      setStopBetaDialogOpen(false);
      setActiveTab('production');
    } catch {
      // Error toast handled by interceptor
    }
  };

  if (loading) {
    return (
      <div className="space-y-6">
        <div className="flex items-center gap-4">
          <Button variant="outline" size="icon" disabled>
            <ArrowLeft className="h-4 w-4" />
          </Button>
          <div className="h-8 w-48 bg-accent animate-pulse rounded" />
        </div>
        <Card>
          <CardContent className="p-6 space-y-4">
            {Array.from({ length: 6 }).map((_, i) => (
              <div key={i} className="space-y-2">
                <div className="h-4 w-20 bg-accent animate-pulse rounded" />
                <div className="h-10 w-full bg-accent animate-pulse rounded" />
              </div>
            ))}
          </CardContent>
        </Card>
      </div>
    );
  }

  return (
    <div className="flex min-h-[calc(100vh-6.5rem)] flex-col gap-4">
      {/* Header */}
      <div className="flex shrink-0 items-center gap-4">
        <Button variant="outline" size="icon" onClick={handleBack}>
          <ArrowLeft className="h-4 w-4" />
        </Button>
        <h1 className="text-2xl font-semibold">{t('config.editConfig')}</h1>
      </div>

      {/* Form Card with Tabs */}
      <Card className="flex-1 gap-3 py-4">
        <CardHeader className="px-5">
          <CardTitle>{t('config.editConfig')}</CardTitle>
        </CardHeader>
        <CardContent className="flex flex-1 flex-col gap-4 px-5">
          {/* Shared fields - always visible */}
          <div className="grid gap-2 md:grid-cols-[4rem_minmax(0,1fr)] md:items-center">
            <Label className="md:text-right">{t('config.dataId')}</Label>
            <div className="h-9 px-3 py-1 rounded-md border bg-muted text-muted-foreground text-sm flex items-center">
              {dataId}
            </div>
          </div>

          <div className="grid gap-2 md:grid-cols-[4rem_minmax(0,1fr)] md:items-center">
            <Label className="md:text-right">{t('config.group')}</Label>
            <div className="h-9 px-3 py-1 rounded-md border bg-muted text-muted-foreground text-sm flex items-center">
              {groupName}
            </div>
          </div>

          <div className="grid gap-2 md:grid-cols-[4rem_minmax(0,1fr)] md:items-start">
            <Label htmlFor="desc" className="md:pt-2 md:text-right">
              {t('config.description')}
            </Label>
            <Textarea
              id="desc"
              value={desc}
              onChange={(e) => setDesc(e.target.value)}
              placeholder={t('config.description')}
              rows={2}
            />
          </div>

          <div className="grid gap-2 md:grid-cols-[4rem_minmax(0,1fr)] md:items-center">
            <Label htmlFor="type" className="md:text-right">{t('config.type')}</Label>
            <Select value={type} onValueChange={(value) => setType(value as ConfigType)}>
              <SelectTrigger id="type">
                <SelectValue placeholder={t('config.type')} />
              </SelectTrigger>
              <SelectContent>
                {CONFIG_TYPES.map((configType) => (
                  <SelectItem key={configType.value} value={configType.value}>
                    {configType.label}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </div>

          {isEditing && activeTab === 'production' && (
            <div className="space-y-2">
              <Label htmlFor="changeMessage">{t('config.changeMessage')}</Label>
              <Textarea
                id="changeMessage"
                value={changeMessage}
                onChange={(e) => setChangeMessage(e.target.value)}
                placeholder={t('config.changeMessagePlaceholder')}
                rows={3}
              />
            </div>
          )}

          <Collapsible open={advancedOpen} onOpenChange={setAdvancedOpen}>
            <div className="rounded-lg border border-dashed bg-muted/20">
              <CollapsibleTrigger asChild>
                <Button
                  type="button"
                  variant="ghost"
                  className="h-auto w-full justify-between px-4 py-3 hover:bg-muted/50"
                >
                  <span className="flex items-center gap-2">
                    <SlidersHorizontal className="h-4 w-4 text-muted-foreground" />
                    <span>{t('config.advancedOptions')}</span>
                    <span className="hidden text-xs font-normal text-muted-foreground sm:inline">
                      {t('config.appName')} · {t('config.tags')}
                    </span>
                  </span>
                  <ChevronDown
                    className={`h-4 w-4 transition-transform ${advancedOpen ? 'rotate-180' : ''}`}
                  />
                </Button>
              </CollapsibleTrigger>
              <CollapsibleContent className="space-y-4 px-4 pb-4 pt-3">
                <div className="grid gap-2 md:grid-cols-[4rem_minmax(0,1fr)] md:items-center">
                  <Label htmlFor="appName" className="md:text-right">{t('config.appName')}</Label>
                  <Input
                    id="appName"
                    value={appName}
                    onChange={(e) => setAppName(e.target.value)}
                    placeholder={t('config.appName')}
                  />
                </div>

                <div className="grid gap-2 md:grid-cols-[4rem_minmax(0,1fr)] md:items-center">
                  <Label htmlFor="tags" className="md:text-right">{t('config.tags')}</Label>
                  <ConfigTagsInput
                    id="tags"
                    value={configTags}
                    onChange={setConfigTags}
                    placeholder={t('config.tagsInputPlaceholder')}
                  />
                </div>
              </CollapsibleContent>
            </div>
          </Collapsible>

          {/* Tabs for Production / Beta content */}
          {isEditing ? (
            <Tabs value={activeTab} onValueChange={handleTabChange} className="flex flex-1 flex-col">
              <TabsList className="self-start">
                <TabsTrigger value="production">{t('config.production')}</TabsTrigger>
                <TabsTrigger value="beta">{t('config.beta')}</TabsTrigger>
              </TabsList>

              <TabsContent value="production" className="flex-1 flex-col data-[state=active]:flex">
                <div className="flex flex-1 flex-col gap-2">
                  <Label>{t('config.content')}</Label>
                  <div className="relative min-h-[240px] flex-1">
                    <MonacoEditor
                      value={content}
                      onChange={setContent}
                      language={type}
                      height="100%"
                      className="absolute inset-0"
                    />
                  </div>
                </div>
              </TabsContent>

              <TabsContent value="beta" className="flex-1 flex-col data-[state=active]:flex">
                {betaLoading ? (
                  <div className="flex flex-1 flex-col gap-4 py-4">
                    <div className="h-4 w-32 bg-accent animate-pulse rounded" />
                    <div className="min-h-[240px] flex-1 bg-accent animate-pulse rounded" />
                  </div>
                ) : (
                  <div className="flex flex-1 flex-col gap-4">
                    {/* Beta IPs */}
                    <div className="grid gap-2 md:grid-cols-[4rem_minmax(0,1fr)] md:items-center">
                      <Label className="md:text-right">{t('config.betaIps')}</Label>
                      <Input
                        value={betaIps}
                        onChange={(e) => setBetaIps(e.target.value)}
                        placeholder={t('config.betaIpsPlaceholder')}
                        disabled={betaExists}
                      />
                    </div>

                    {/* Beta content editor */}
                    <div className="flex flex-1 flex-col gap-2">
                      <Label>{t('config.content')}</Label>
                      <div className="relative min-h-[240px] flex-1">
                        <MonacoEditor
                          value={betaContent}
                          onChange={setBetaContent}
                          language={type}
                          height="100%"
                          className="absolute inset-0"
                        />
                      </div>
                    </div>
                  </div>
                )}
              </TabsContent>
            </Tabs>
          ) : (
            <div className="flex flex-1 flex-col gap-2">
              <Label>{t('config.content')}</Label>
              <div className="relative min-h-[240px] flex-1">
                <MonacoEditor
                  value={content}
                  onChange={setContent}
                  language={type}
                  height="100%"
                  className="absolute inset-0"
                />
              </div>
            </div>
          )}
        </CardContent>
      </Card>

      {/* Footer Actions */}
      <div className="flex shrink-0 items-center justify-end gap-4">
        <Button variant="outline" onClick={handleCancel} disabled={publishing || betaPublishing}>
          {t('common.cancel')}
        </Button>

        {activeTab === 'beta' && isEditing ? (
          <>
            {betaExists && (
              <Button
                variant="destructive"
                onClick={() => setStopBetaDialogOpen(true)}
                disabled={betaPublishing}
              >
                {t('config.stopBeta')}
              </Button>
            )}
            <Button onClick={handleBetaPublish} disabled={betaPublishing}>
              {betaPublishing ? t('common.loading') : t('config.betaPublish')}
            </Button>
          </>
        ) : (
          <Button onClick={handleSubmit} disabled={publishing}>
            {publishing ? t('common.loading') : t('config.publish')}
          </Button>
        )}
      </div>

      {/* Stop Beta Confirmation Dialog */}
      <Dialog open={stopBetaDialogOpen} onOpenChange={setStopBetaDialogOpen}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>{t('config.stopBeta')}</DialogTitle>
            <DialogDescription>{t('config.stopBetaConfirm')}</DialogDescription>
          </DialogHeader>
          <DialogFooter>
            <Button variant="outline" onClick={() => setStopBetaDialogOpen(false)}>
              {t('common.cancel')}
            </Button>
            <Button variant="destructive" onClick={handleStopBeta}>
              {t('common.confirm')}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      {/* Publish Diff Confirmation Dialog */}
      <Dialog
        open={publishConfirmOpen}
        onOpenChange={(open) => {
          if (!publishing) {
            setPublishConfirmOpen(open);
          }
        }}
      >
        <DialogContent className="max-w-[90vw] w-[90vw]">
          <DialogHeader>
            <DialogTitle>{t('config.publishConfirmTitle')}</DialogTitle>
            <DialogDescription>{t('config.publishConfirmDescription')}</DialogDescription>
          </DialogHeader>
          <div className="grid gap-3 rounded-md border bg-muted/40 p-4 text-sm md:grid-cols-3">
            <div>
              <div className="text-muted-foreground">{t('config.dataId')}</div>
              <div className="font-medium break-all">{dataId}</div>
            </div>
            <div>
              <div className="text-muted-foreground">{t('config.group')}</div>
              <div className="font-medium break-all">{groupName}</div>
            </div>
            <div>
              <div className="text-muted-foreground">{t('common.namespace')}</div>
              <div className="font-medium break-all">{urlNamespace || 'public'}</div>
            </div>
          </div>
          <div className="flex justify-between text-sm text-muted-foreground">
            <span>{t('config.currentPublishedContent')}</span>
            <span>{t('config.pendingPublishContent')}</span>
          </div>
          <DiffEditor
            original={loadedSnapshot?.content || ''}
            modified={content}
            language={type}
            height="500px"
          />
          <DialogFooter>
            <Button
              variant="outline"
              onClick={() => setPublishConfirmOpen(false)}
              disabled={publishing}
            >
              {t('common.cancel')}
            </Button>
            <Button onClick={publishConfig} disabled={publishing}>
              {publishing ? t('common.loading') : t('config.publish')}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      {/* Duplicate Key Warning Dialog */}
      <Dialog open={duplicateDialogOpen} onOpenChange={setDuplicateDialogOpen}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>{t('config.duplicateKeyWarningTitle')}</DialogTitle>
            <DialogDescription>{t('config.duplicateKeyWarningDescription')}</DialogDescription>
          </DialogHeader>
          <ul className="max-h-64 list-disc overflow-y-auto rounded-md border bg-muted/40 py-3 pl-9 pr-3 font-mono text-sm break-all">
            {duplicateKeys.slice(0, MAX_VISIBLE_DUPLICATE_KEYS).map((key) => (
              <li key={key}>{key}</li>
            ))}
          </ul>
          {duplicateKeys.length > MAX_VISIBLE_DUPLICATE_KEYS && (
            <p className="text-sm text-muted-foreground">
              {t('config.duplicateKeyMore', { count: duplicateKeys.length - MAX_VISIBLE_DUPLICATE_KEYS })}
            </p>
          )}
          <DialogFooter>
            <Button variant="outline" onClick={() => setDuplicateDialogOpen(false)}>
              {t('common.cancel')}
            </Button>
            <Button variant="destructive" onClick={continueAfterDuplicateWarning}>
              {t('config.publishAnyway')}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </div>
  );
}
