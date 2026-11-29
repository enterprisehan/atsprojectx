import React, { useState, useRef, useEffect } from "react";
import {
  useReactTable,
  getCoreRowModel,
  getSortedRowModel,
  getFilteredRowModel,
  getPaginationRowModel,
  flexRender,
} from "@tanstack/react-table";
import {
  ArrowUpDown,
  ArrowUp,
  ArrowDown,
  ChevronLeft,
  ChevronRight,
  SlidersHorizontal,
  Search,
  Check,
  RotateCcw,
  X,
} from "lucide-react";
import { TableSkeleton } from "./Skeletons.jsx";
import { Button } from "./Button.jsx";

function getColumnTitle(col) {
  if (typeof col.columnDef.header === "string") return col.columnDef.header;
  const idMap = {
    dateCreated: "Date",
    dataUpdatedDate: "Last Updated",
    applicationId: "Application ID",
    jobs: "Job ID",
    applicationStatus: "Status",
    name: "Name",
    experience: "Experience",
    email: "Email",
    mobile: "Mobile",
    department: "Department",
    hiringManager: "Hiring Manager",
    position: "Position",
    client: "Client",
    recruiter: "Recruiter",
  };
  if (idMap[col.id]) return idMap[col.id];
  return col.id.replace(/([A-Z])/g, " $1").replace(/^./, (s) => s.toUpperCase()).trim();
}

export function DataTable({
  data = [],
  columns = [],
  loading = false,
  emptyMessage = "No records found",
  pageCount,
  pageIndex,
  onPageChange,
  totalItems,
  pageSize = 25,
  enableColumnToggle = true,
  className = "",
}) {
  const [sorting, setSorting] = useState([]);
  const [globalFilter, setGlobalFilter] = useState("");
  const [columnVisibility, setColumnVisibility] = useState({});
  const [showColMenu, setShowColMenu] = useState(false);
  const [colSearch, setColSearch] = useState("");
  const colMenuRef = useRef(null);

  useEffect(() => {
    function handleClickOutside(event) {
      if (colMenuRef.current && !colMenuRef.current.contains(event.target)) {
        setShowColMenu(false);
      }
    }
    function handleKeyDown(event) {
      if (event.key === "Escape") {
        setShowColMenu(false);
      }
    }
    if (showColMenu) {
      document.addEventListener("mousedown", handleClickOutside);
      document.addEventListener("keydown", handleKeyDown);
    }
    return () => {
      document.removeEventListener("mousedown", handleClickOutside);
      document.removeEventListener("keydown", handleKeyDown);
    };
  }, [showColMenu]);

  const table = useReactTable({
    data,
    columns,
    state: {
      sorting,
      globalFilter,
      columnVisibility,
    },
    onSortingChange: setSorting,
    onGlobalFilterChange: setGlobalFilter,
    onColumnVisibilityChange: setColumnVisibility,
    getCoreRowModel: getCoreRowModel(),
    getSortedRowModel: getSortedRowModel(),
    getFilteredRowModel: getFilteredRowModel(),
    getPaginationRowModel: getPaginationRowModel(),
    initialState: {
      pagination: {
        pageSize,
      },
    },
  });

  if (loading) {
    return <TableSkeleton rows={8} cols={columns.length || 5} />;
  }

  const toggleableColumns = table
    .getAllLeafColumns()
    .filter((col) => col.id !== "select" && col.id !== "actions" && col.columnDef.enableHiding !== false);

  const visibleCount = toggleableColumns.filter((c) => c.getIsVisible()).length;
  const filteredColumns = toggleableColumns.filter((c) =>
    getColumnTitle(c).toLowerCase().includes(colSearch.toLowerCase().trim())
  );

  return (
    <div className={`w-full flex flex-col gap-3 ${className}`}>
      {/* Table Toolbar controls (Column Visibility) */}
      {enableColumnToggle && (
        <div className="flex items-center justify-end gap-2 px-1">
          <div className="relative" ref={colMenuRef}>
            <Button
              variant="outline"
              size="sm"
              icon={SlidersHorizontal}
              onClick={() => {
                setShowColMenu((v) => !v);
                setColSearch("");
              }}
              className={showColMenu ? "border-primary text-primary bg-primary/10" : ""}
            >
              Columns
              <span className="ml-1 px-1.5 py-0.2 rounded-full text-[10.5px] bg-surface-2 text-text-muted border border-border">
                {visibleCount}/{toggleableColumns.length}
              </span>
            </Button>
            {showColMenu && (
              <div
                className="absolute right-0 mt-1.5 w-64 bg-surface border border-border rounded-2xl shadow-xl p-3 z-50 flex flex-col gap-2 ring-1 ring-black/5 dark:ring-white/10"
              >
                {/* Header with Title & Quick Controls */}
                <div className="flex items-center justify-between pb-1.5 border-b border-border/80">
                  <div className="flex items-center gap-1.5">
                    <span className="text-[11px] font-bold text-text uppercase tracking-wider">
                      Columns
                    </span>
                    <span className="text-[10.5px] text-text-muted">
                      ({visibleCount}/{toggleableColumns.length})
                    </span>
                  </div>
                  <div className="flex items-center gap-2">
                    <button
                      type="button"
                      onClick={() => toggleableColumns.forEach((c) => c.toggleVisibility(true))}
                      className="text-[10.5px] text-primary hover:underline font-semibold cursor-pointer"
                    >
                      Show All
                    </button>
                    <span className="text-text-faint text-[10px]">·</span>
                    <button
                      type="button"
                      onClick={() => toggleableColumns.forEach((c) => c.toggleVisibility(false))}
                      className="text-[10.5px] text-text-muted hover:text-text hover:underline font-medium cursor-pointer"
                    >
                      Hide All
                    </button>
                  </div>
                </div>

                {/* Quick Search */}
                {toggleableColumns.length > 5 && (
                  <div className="relative my-0.5">
                    <Search className="w-3.5 h-3.5 absolute left-2 top-1/2 -translate-y-1/2 text-text-faint pointer-events-none" />
                    <input
                      type="text"
                      placeholder="Search columns…"
                      value={colSearch}
                      onChange={(e) => setColSearch(e.target.value)}
                      className="w-full h-8 pl-7 pr-6 text-xs rounded-xl border border-border bg-surface-2 text-text focus:outline-none focus:ring-1.5 focus:ring-primary transition-all"
                    />
                    {colSearch && (
                      <button
                        type="button"
                        onClick={() => setColSearch("")}
                        className="absolute right-1.5 top-1/2 -translate-y-1/2 text-text-faint hover:text-text p-0.5"
                      >
                        <X className="w-3 h-3" />
                      </button>
                    )}
                  </div>
                )}

                {/* Column Checklist */}
                <div className="max-h-64 overflow-y-auto space-y-0.5 pr-0.5">
                  {filteredColumns.length === 0 ? (
                    <div className="py-3 text-center text-xs text-text-faint">
                      No matching columns
                    </div>
                  ) : (
                    filteredColumns.map((col) => {
                      const isVisible = col.getIsVisible();
                      return (
                        <label
                          key={col.id}
                          className={`flex items-center justify-between gap-2.5 px-2.5 py-1.5 rounded-lg cursor-pointer text-xs font-medium select-none transition-all ${
                            isVisible
                              ? "text-text hover:bg-surface-2"
                              : "text-text-faint hover:bg-surface-2 hover:text-text-muted opacity-75"
                          }`}
                        >
                          <div className="flex items-center gap-2.5 min-w-0">
                            <input
                              type="checkbox"
                              checked={isVisible}
                              onChange={col.getToggleVisibilityHandler()}
                              className="w-3.5 h-3.5 rounded border-border text-primary focus:ring-primary/20 cursor-pointer shrink-0"
                            />
                            <span className="whitespace-nowrap select-none font-medium">
                              {getColumnTitle(col)}
                            </span>
                          </div>
                          {isVisible && (
                            <Check className="w-3.5 h-3.5 text-primary shrink-0" />
                          )}
                        </label>
                      );
                    })
                  )}
                </div>
              </div>
            )}
          </div>
        </div>
      )}

      {/* Main Scrollable Table Wrapper */}
      <div className="w-full overflow-auto max-h-[calc(100vh-280px)] min-h-[220px] rounded-2xl border border-border bg-surface shadow-xs relative">
        <table className="w-full min-w-max text-left text-sm border-collapse">
          {/* Sticky Header */}
          <thead className="sticky top-0 z-10 bg-surface-2 text-text-faint text-[11px] uppercase font-bold tracking-wider select-none border-b border-border shadow-2xs">
            {table.getHeaderGroups().map((headerGroup) => (
              <tr key={headerGroup.id}>
                {headerGroup.headers.map((header) => (
                  <th
                    key={header.id}
                    aria-sort={
                      header.column.getCanSort()
                        ? header.column.getIsSorted() === "asc"
                          ? "ascending"
                          : header.column.getIsSorted() === "desc"
                          ? "descending"
                          : "none"
                        : undefined
                    }
                    className="px-4 py-3.5 border-b border-border whitespace-nowrap"
                    style={{ width: header.getSize() !== 150 ? header.getSize() : undefined }}
                  >
                    {header.isPlaceholder ? null : (
                      <div
                        className={`flex items-center gap-1.5 ${
                          header.column.getCanSort() ? "cursor-pointer select-none hover:text-text transition-colors" : ""
                        }`}
                        onClick={header.column.getToggleSortingHandler()}
                      >
                        {flexRender(header.column.columnDef.header, header.getContext())}
                        {header.column.getCanSort() && (
                          <span className="text-text-faint">
                            {header.column.getIsSorted() === "asc" ? (
                              <ArrowUp className="w-3.5 h-3.5 text-primary" />
                            ) : header.column.getIsSorted() === "desc" ? (
                              <ArrowDown className="w-3.5 h-3.5 text-primary" />
                            ) : (
                              <ArrowUpDown className="w-3.5 h-3.5 opacity-40 hover:opacity-100" />
                            )}
                          </span>
                        )}
                      </div>
                    )}
                  </th>
                ))}
              </tr>
            ))}
          </thead>

          {/* Table Body */}
          <tbody className="divide-y divide-border/60">
            {table.getRowModel().rows?.length ? (
              table.getRowModel().rows.map((row) => (
                <tr
                  key={row.id}
                  className="hover:bg-surface-2/70 transition-colors duration-150"
                >
                  {row.getVisibleCells().map((cell) => (
                    <td key={cell.id} className="px-4 py-3 whitespace-nowrap align-middle text-xs">
                      {flexRender(cell.column.columnDef.cell, cell.getContext())}
                    </td>
                  ))}
                </tr>
              ))
            ) : (
              <tr>
                <td
                  colSpan={columns.length}
                  className="px-4 py-12 text-center text-text-muted text-sm"
                >
                  {emptyMessage}
                </td>
              </tr>
            )}
          </tbody>
        </table>
      </div>

      {/* Pagination Footer */}
      <div className="flex items-center justify-between px-1 py-1 text-xs text-text-muted">
        <div>
          {totalItems !== undefined ? (
            <span>Total records: <strong>{totalItems}</strong></span>
          ) : (
            <span>
              Showing {table.getFilteredRowModel().rows.length} record(s)
            </span>
          )}
        </div>
        <div className="flex items-center gap-2">
          {pageIndex !== undefined && onPageChange ? (
            <>
              <span>
                Page <strong>{pageIndex}</strong> of <strong>{pageCount || 1}</strong>
              </span>
              <div className="flex items-center gap-1">
                <Button
                  variant="outline"
                  size="sm"
                  disabled={pageIndex <= 1}
                  onClick={() => onPageChange(pageIndex - 1)}
                  icon={ChevronLeft}
                  aria-label="Previous page"
                />
                <Button
                  variant="outline"
                  size="sm"
                  disabled={pageIndex >= (pageCount || 1)}
                  onClick={() => onPageChange(pageIndex + 1)}
                  icon={ChevronRight}
                  aria-label="Next page"
                />
              </div>
            </>
          ) : (
            <>
              <span>
                Page <strong>{table.getState().pagination.pageIndex + 1}</strong> of{" "}
                <strong>{table.getPageCount() || 1}</strong>
              </span>
              <div className="flex items-center gap-1">
                <Button
                  variant="outline"
                  size="sm"
                  disabled={!table.getCanPreviousPage()}
                  onClick={() => table.previousPage()}
                  icon={ChevronLeft}
                  aria-label="Previous page"
                />
                <Button
                  variant="outline"
                  size="sm"
                  disabled={!table.getCanNextPage()}
                  onClick={() => table.nextPage()}
                  icon={ChevronRight}
                  aria-label="Next page"
                />
              </div>
            </>
          )}
        </div>
      </div>
    </div>
  );
}
