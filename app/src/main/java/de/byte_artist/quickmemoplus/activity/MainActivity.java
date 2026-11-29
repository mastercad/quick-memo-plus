package de.byte_artist.quickmemoplus.activity;

import android.content.Intent;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SearchView;
import androidx.appcompat.widget.Toolbar;

import android.content.res.ColorStateList;
import android.os.Bundle;
import android.text.Html;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.StaggeredGridLayoutManager;
import androidx.lifecycle.Lifecycle;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RelativeLayout;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Locale;

import de.byte_artist.quickmemoplus.R;
import de.byte_artist.quickmemoplus.adapter.MemoEntityAdapter;
import de.byte_artist.quickmemoplus.db.MemoDbModel;
import de.byte_artist.quickmemoplus.db.MemoGroupDbModel;
import de.byte_artist.quickmemoplus.entity.MemoEntity;
import de.byte_artist.quickmemoplus.entity.MemoGroupEntity;


public class MainActivity extends AppCompatActivity {

    private static final String SEARCH_QUERY_STATE = "search_query";
    private static final String SEARCH_OPEN_STATE = "search_open";

    private RelativeLayout mRelativeLayout;
    private RecyclerView memoGallery;
    private GridLayoutManager compactGallery;
    private MemoEntityAdapter mAdapter;
    private Onboarding onboarding;
    private FloatingActionButton addButton;
    private ArrayList<MemoEntity> allMemos = new ArrayList<>();
    private MenuItem memoSearch;
    private String searchQuery = "";
    private final ActivityResultLauncher<Intent> memoEditor = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK) {
                    submitMemos(new MemoDbModel(getApplicationContext()).load());
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {

//        this.getApplicationContext().deleteDatabase(DbModel.DATABASE_NAME);

        // Request window feature action bar
//        requestWindowFeature(Window.FEATURE_ACTION_BAR);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        onboarding = new Onboarding(this);

        Log.d("MAINACTIVITY", "onCreate");

//        Toolbar myToolbar = findViewById(R.id.my_toolbar);
//        setSupportActionBar(myToolbar);

        // Change the action bar color
//        if (null != getSupportActionBar()) {
//            getSupportActionBar().setBackgroundDrawable(new ColorDrawable(Color.RED));
//        }

        // Get the widgets reference from XML layout
        mRelativeLayout = findViewById(R.id.rl);
        SystemBarInsets.apply(getWindow(), mRelativeLayout);
        RecyclerView mRecyclerView = findViewById(R.id.recycler_view);
        memoGallery = mRecyclerView;

        final MemoDbModel memoDbModel = new MemoDbModel(this.getApplicationContext());
        ArrayList<MemoEntity> initialMemos = memoDbModel.load();

        // Define a layout for RecyclerView
        GridLayoutManager mLayoutManager = new GridLayoutManager(this, 2) {
            @Override
            public void onLayoutCompleted(RecyclerView.State state) {
                super.onLayoutCompleted(state);
                memoGallery.post(() -> keepCompactPreviewClear(this));
            }

            @Override
            public int scrollVerticallyBy(int dy, RecyclerView.Recycler recycler, RecyclerView.State state) {
                int scrolled = super.scrollVerticallyBy(dy, recycler, state);
                if (!mAdapter.hasAlignedBottom()) {
                    memoGallery.post(() -> keepCompactPreviewClear(this));
                }
                return scrolled;
            }
        };
        compactGallery = mLayoutManager;
        mLayoutManager.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                int count = mAdapter.getItemCount();
                return count == 2 || (count % 2 == 1 && position == count - 1) ? 2 : 1;
            }
        });
        // Initialize a new instance of RecyclerView Adapter instance
        mAdapter = new MemoEntityAdapter(this);

        // Set the adapter for RecyclerView
        mRecyclerView.setAdapter(mAdapter);
        configureSearch(savedInstanceState);
        submitMemos(initialMemos);
        new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(
                0, ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT) {
            @Override
            public boolean onMove(RecyclerView recyclerView, RecyclerView.ViewHolder source,
                                  RecyclerView.ViewHolder target) {
                return false;
            }

            @Override
            public float getSwipeThreshold(RecyclerView.ViewHolder viewHolder) {
                // ItemTouchHelper measures the threshold against the RecyclerView width.
                return 0.35f * viewHolder.itemView.getWidth() / mRecyclerView.getWidth();
            }

            @Override
            public void onSwiped(RecyclerView.ViewHolder viewHolder, int direction) {
                int position = viewHolder.getBindingAdapterPosition();
                if (position != RecyclerView.NO_POSITION) {
                    MemoEntity memo = mAdapter.getCurrentList().get(position);
                    mAdapter.notifyItemChanged(position);
                    confirmMemoRemoval(memo);
                }
            }
        }).attachToRecyclerView(mRecyclerView);

        final MainActivity self = this;

        FloatingActionButton fab = new FloatingActionButton(this);
        addButton = fab;
//        fab.setId(View.generateViewId());
        fab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                MemoEntity currentMemoEntity = new MemoEntity();

                MemoGroupDbModel memoGroupDbModel = new MemoGroupDbModel(self);
                MemoGroupEntity memoGroupEntity = memoGroupDbModel.findMemoGroupById(1);
                currentMemoEntity.setGroup(memoGroupEntity);
                openMemo(currentMemoEntity);
            }
        });
        fab.setImageResource(R.drawable.add);
        fab.setContentDescription(getString(R.string.add_memo));
        int buttonSize = getResources().getDimensionPixelSize(R.dimen.fab_size);
        fab.setCustomSize(buttonSize);
        fab.setBackgroundTintList(ColorStateList.valueOf(getColor(R.color.colorPrimaryDark)));
        fab.setRippleColor(getColor(R.color.blue));
        fab.setFocusable(true);

        RelativeLayout.LayoutParams layout = new RelativeLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );

        layout.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
        layout.addRule(RelativeLayout.ALIGN_PARENT_END);
        int margin = getResources().getDimensionPixelSize(R.dimen.fab_margin);
        layout.setMargins(margin, margin, margin, margin);
        fab.setLayoutParams(layout);
        mRecyclerView.addOnLayoutChangeListener((view, left, top, right, bottom,
                                               oldLeft, oldTop, oldRight, oldBottom) ->
                view.post(() -> {
                    mAdapter.setGalleryHeight(view.getHeight());
                    if (right - left != oldRight - oldLeft) {
                        mAdapter.resetBottomAlignment();
                    }
                }));

        this.mRelativeLayout.addView(fab);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putString(SEARCH_QUERY_STATE, searchQuery);
        outState.putBoolean(SEARCH_OPEN_STATE, memoSearch.isActionViewExpanded());
        super.onSaveInstanceState(outState);
    }

    private void configureSearch(Bundle savedInstanceState) {
        Toolbar toolbar = findViewById(R.id.my_toolbar);
        toolbar.inflateMenu(R.menu.memo_search);
        memoSearch = toolbar.getMenu().findItem(R.id.action_search_memos);
        SearchView searchView = (SearchView) memoSearch.getActionView();
        searchView.setQueryHint(getString(R.string.search_memos));
        searchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String query) {
                searchView.clearFocus();
                return true;
            }

            @Override
            public boolean onQueryTextChange(String query) {
                setSearchQuery(query);
                return true;
            }
        });
        memoSearch.setOnActionExpandListener(new MenuItem.OnActionExpandListener() {
            @Override
            public boolean onMenuItemActionExpand(MenuItem item) {
                onboarding.dismiss();
                return true;
            }

            @Override
            public boolean onMenuItemActionCollapse(MenuItem item) {
                setSearchQuery("");
                return true;
            }
        });
        if (savedInstanceState != null && savedInstanceState.getBoolean(SEARCH_OPEN_STATE)) {
            String restoredQuery = savedInstanceState.getString(SEARCH_QUERY_STATE, "");
            searchQuery = restoredQuery;
            toolbar.post(() -> {
                memoSearch.expandActionView();
                searchView.setQuery(restoredQuery, false);
                searchView.clearFocus();
            });
        }
    }

    private void setSearchQuery(String query) {
        if (!searchQuery.equals(query)) {
            searchQuery = query;
            updateVisibleMemos();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        showOverviewHint();
    }

    @Override
    protected void onStop() {
        onboarding.dismiss();
        super.onStop();
    }

    private void showOverviewHint() {
        mRelativeLayout.post(() -> {
            if (addButton != null && !memoSearch.isActionViewExpanded()
                    && getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) {
                Onboarding.Hint hint = mAdapter.getItemCount() == 0
                        ? Onboarding.Hint.CREATE : Onboarding.Hint.REMOVE;
                onboarding.showOnce(mRelativeLayout, addButton, hint);
            }
        });
    }

    public void openMemo(MemoEntity memo) {
        Intent intent = new Intent(this, MemoActivity.class);
        intent.putExtra("memoEntity", memo);
        memoEditor.launch(intent);
    }

    private void submitMemos(ArrayList<MemoEntity> memos) {
        allMemos = memos;
        updateVisibleMemos();
    }

    private void updateVisibleMemos() {
        String query = searchQuery.trim().toLowerCase(Locale.ROOT);
        ArrayList<MemoEntity> visible = allMemos;
        if (!query.isEmpty()) {
            visible = new ArrayList<>();
            for (MemoEntity memo : allMemos) {
                String html = memo.getText();
                if (html != null && Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY).toString()
                        .toLowerCase(Locale.ROOT).contains(query)) {
                    visible.add(memo);
                }
            }
        }
        mAdapter.submitList(visible, () -> {
            RecyclerView.LayoutManager current = memoGallery.getLayoutManager();
            boolean staggered = MemoEntityAdapter.usesStaggeredLayout(mAdapter.getItemCount());
            if (current == null || staggered != (current instanceof StaggeredGridLayoutManager)) {
                memoGallery.setLayoutManager(staggered
                        ? new BottomAlignedGallery(memoGallery, mAdapter) : compactGallery);
            }
            findViewById(R.id.no_search_results).setVisibility(
                    !query.isEmpty() && mAdapter.getItemCount() == 0 ? View.VISIBLE : View.GONE);
            showOverviewHint();
        });
    }

    private void keepCompactPreviewClear(GridLayoutManager layoutManager) {
        if (memoGallery.getLayoutManager() != layoutManager || mAdapter.hasAlignedBottom()
                || addButton == null || addButton.getHeight() == 0) {
            return;
        }
        int last = mAdapter.getItemCount() - 1;
        View card = layoutManager.findViewByPosition(last);
        if (card == null || card.getBottom() + memoGallery.getTop() <= addButton.getTop()) {
            return;
        }
        mAdapter.keepPreviewClear(last, card);
    }

    private void confirmMemoRemoval(MemoEntity memo) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.remove_memo_title)
                .setMessage(R.string.remove_memo_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.remove_memo, (dialog, which) -> {
                    new MemoDbModel(getApplicationContext()).delete(memo);
                    submitMemos(new MemoDbModel(getApplicationContext()).load());
                })
                .show();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        // Inflate the menu; this adds items to the action bar if it is present.
        getMenuInflater().inflate(R.menu.menu_main, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        // Handle action bar item clicks here. The action bar will
        // automatically handle clicks on the Home/Up button, so long
        // as you specify a parent activity in AndroidManifest.xml.
        int id = item.getItemId();

        //noinspection SimplifiableIfStatement
        if (id == R.id.menu_all_memos) {
            Toast.makeText(MainActivity.this, R.string.all_notes_selected, Toast.LENGTH_LONG).show();
            return true;
        }

        return super.onOptionsItemSelected(item);
    }
}
